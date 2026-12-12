import { AuditSeverity, Currency } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { prisma } from "@/lib/prisma";
import { checkRateLimit, getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { getStripeClient } from "@/lib/stripe";
import { createTopUpCheckoutSchema } from "@/lib/validators/stripe";

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const ip = getClientIp(request);
  const rate = await checkRateLimit(`topup:checkout:${auth.session.user.id}:${ip}`, 15, 300);
  if (!rate.allowed) {
    return NextResponse.json(
      { error: "Too many top-up requests. Please wait before retrying." },
      { status: 429, headers: { "Retry-After": String(rate.retryAfterSeconds) } }
    );
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const headerKey = request.headers.get("idempotency-key")?.trim();
  const payload =
    typeof body === "object" && body !== null
      ? {
          ...(body as Record<string, unknown>),
          idempotencyKey: (body as Record<string, unknown>).idempotencyKey ?? headerKey,
        }
      : body;

  const parsed = createTopUpCheckoutSchema.safeParse(payload);
  if (!parsed.success) {
    return NextResponse.json(
      { error: "Validation failed", details: parsed.error.flatten().fieldErrors },
      { status: 400 }
    );
  }

  const account = await prisma.bankAccount.findFirst({
    where: {
      id: parsed.data.accountId,
      userId: auth.session.user.id,
      isSystem: false,
    },
  });

  if (!account) {
    return NextResponse.json({ error: "Target bank account not found" }, { status: 404 });
  }
  if (account.isFrozen) {
    return NextResponse.json({ error: "Cannot top up a frozen bank account" }, { status: 403 });
  }

  if (
    (parsed.data.paymentMethod === "ideal" || parsed.data.paymentMethod === "sepa_debit") &&
    account.currency !== Currency.EUR
  ) {
    return NextResponse.json(
      { error: `${parsed.data.paymentMethod} is only supported for EUR accounts` },
      { status: 400 }
    );
  }

  // If this idempotency key already completed via webhook, surface cleanly
  const alreadyCredited = await prisma.ledgerTransaction.findUnique({
    where: { idempotencyKey: `stripe:${parsed.data.idempotencyKey}` },
    select: { id: true },
  });
  if (alreadyCredited) {
    return NextResponse.json({ error: "This top-up idempotency key has already been credited" }, { status: 409 });
  }

  const origin = process.env.APP_ORIGIN?.trim() || request.nextUrl.origin;

  try {
    const stripe = getStripeClient();
    const session = await stripe.checkout.sessions.create(
      {
        mode: "payment",
        customer_email: auth.session.user.email,
        payment_method_types: [parsed.data.paymentMethod],
        line_items: [
          {
            quantity: 1,
            price_data: {
              currency: account.currency.toLowerCase(),
              unit_amount: Number(parsed.data.amountCents),
              product_data: {
                name: `NovaBank Demo Top-Up (${account.currency})`,
                description: `Test-mode wallet credit to ${account.iban}`,
              },
            },
          },
        ],
        metadata: {
          userId: auth.session.user.id,
          accountId: account.id,
          currency: account.currency,
          amountCents: parsed.data.amountCents.toString(),
          paymentMethod: parsed.data.paymentMethod,
          idempotencyKey: parsed.data.idempotencyKey,
        },
        success_url: `${origin}/dashboard?topup=pending&session_id={CHECKOUT_SESSION_ID}`,
        cancel_url: `${origin}/dashboard?topup=cancelled`,
      },
      {
        idempotencyKey: `checkout_${auth.session.user.id}_${parsed.data.idempotencyKey}`,
      }
    );

    await writeAuditLog({
      actorUserId: auth.session.user.id,
      targetUserId: auth.session.user.id,
      action: "STRIPE_CHECKOUT_CREATED",
      severity: AuditSeverity.INFO,
      ipAddress: ip,
      userAgent: request.headers.get("user-agent") ?? undefined,
      metadata: {
        checkoutSessionId: session.id,
        accountId: account.id,
        currency: account.currency,
        amountCents: parsed.data.amountCents.toString(),
        paymentMethod: parsed.data.paymentMethod,
      },
    });

    return NextResponse.json({
      checkoutSessionId: session.id,
      checkoutUrl: session.url,
    });
  } catch (err) {
    const message = err instanceof Error ? err.message : "Failed to initialize Stripe test checkout";
    return NextResponse.json({ error: message }, { status: 502 });
  }
}
