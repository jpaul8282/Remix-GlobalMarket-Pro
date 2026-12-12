import { AuditSeverity, Currency, Prisma } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import Stripe from "stripe";
import { writeAuditLog } from "@/lib/audit";
import { postVerifiedStripeTopUp } from "@/lib/ledger";
import { prisma } from "@/lib/prisma";
import { getStripeClient, getStripeWebhookSecret } from "@/lib/stripe";

function isUniqueConstraintError(err: unknown): boolean {
  return (
    err instanceof Prisma.PrismaClientKnownRequestError && err.code === "P2002"
  );
}

export async function POST(request: NextRequest) {
  const signature = request.headers.get("stripe-signature");
  if (!signature) {
    return NextResponse.json({ error: "Missing stripe-signature header" }, { status: 400 });
  }

  let rawBody: string;
  try {
    rawBody = await request.text();
  } catch {
    return NextResponse.json({ error: "Unable to read webhook payload" }, { status: 400 });
  }

  let event: Stripe.Event;
  try {
    const stripe = getStripeClient();
    const webhookSecret = getStripeWebhookSecret();
    event = stripe.webhooks.constructEvent(rawBody, signature, webhookSecret);
  } catch (err) {
    const msg = err instanceof Error ? err.message : "Invalid Stripe webhook signature";
    return NextResponse.json({ error: msg }, { status: 400 });
  }

  // Fast idempotency check
  const existingEvent = await prisma.stripeWebhookEvent.findUnique({
    where: { stripeEventId: event.id },
    select: { id: true },
  });
  if (existingEvent) {
    return NextResponse.json({ received: true, duplicate: true }, { status: 200 });
  }

  try {
    await prisma.$transaction(
      async (tx) => {
        const sessionObj = event.data.object as Stripe.Checkout.Session;
        const checkoutSessionId =
          event.type.startsWith("checkout.session.") ? sessionObj.id : null;
        const paymentIntentId =
          event.type.startsWith("checkout.session.") && typeof sessionObj.payment_intent === "string"
            ? sessionObj.payment_intent
            : null;

        await tx.stripeWebhookEvent.create({
          data: {
            stripeEventId: event.id,
            eventType: event.type,
            checkoutSessionId,
            paymentIntentId,
            payload: event as unknown as Prisma.InputJsonValue,
          },
        });

        const shouldCredit =
          (event.type === "checkout.session.completed" && sessionObj.payment_status === "paid") ||
          event.type === "checkout.session.async_payment_succeeded";

        if (shouldCredit) {
          const meta = sessionObj.metadata ?? {};
          const userId = meta.userId;
          const accountId = meta.accountId;
          const currencyRaw = meta.currency?.toUpperCase();
          const amountRaw = meta.amountCents;
          const idempotencyKey = meta.idempotencyKey ?? sessionObj.id;

          if (
            !userId ||
            !accountId ||
            !currencyRaw ||
            !["EUR", "USD", "GBP"].includes(currencyRaw) ||
            !amountRaw ||
            !/^\d+$/.test(amountRaw)
          ) {
            throw new Error("Stripe Checkout session missing required ledger metadata");
          }

          await postVerifiedStripeTopUp(
            {
              targetAccountId: accountId,
              userId,
              currency: currencyRaw as Currency,
              amountCents: BigInt(amountRaw),
              idempotencyKey: `stripe:${idempotencyKey}`,
              checkoutSessionId: sessionObj.id,
              paymentIntentId,
              paymentMethodType: meta.paymentMethod ?? sessionObj.payment_method_types?.[0] ?? "card",
            },
            tx
          );
        } else if (event.type === "checkout.session.async_payment_failed") {
          const meta = sessionObj.metadata ?? {};
          await writeAuditLog(
            {
              actorUserId: meta.userId ?? null,
              targetUserId: meta.userId ?? null,
              action: "STRIPE_TOPUP_FAILED",
              severity: AuditSeverity.WARN,
              metadata: {
                checkoutSessionId: sessionObj.id,
                stripeEventId: event.id,
              },
            },
            tx
          );
        }
      },
      { isolationLevel: Prisma.TransactionIsolationLevel.Serializable }
    );

    return NextResponse.json({ received: true, duplicate: false }, { status: 200 });
  } catch (err) {
    if (isUniqueConstraintError(err)) {
      return NextResponse.json({ received: true, duplicate: true }, { status: 200 });
    }
    const message = err instanceof Error ? err.message : "Webhook processing error";
    return NextResponse.json({ error: message }, { status: 500 });
  }
}
