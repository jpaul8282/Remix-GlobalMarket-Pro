import { NextRequest, NextResponse } from "next/server";
import { prisma } from "@/lib/prisma";
import { requireAuthenticatedUser } from "@/lib/session";

export async function GET(request: NextRequest) {
  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const sessionId = request.nextUrl.searchParams.get("sessionId")?.trim();
  if (!sessionId) {
    return NextResponse.json({ error: "sessionId query parameter is required" }, { status: 400 });
  }

  const event = await prisma.stripeWebhookEvent.findFirst({
    where: { checkoutSessionId: sessionId },
    orderBy: { processedAt: "desc" },
    select: { eventType: true, processedAt: true },
  });

  const ledgerTx = await prisma.ledgerTransaction.findFirst({
    where: {
      initiatorUserId: auth.session.user.id,
      type: "TOPUP",
      metadata: {
        path: ["checkoutSessionId"],
        equals: sessionId,
      },
    },
    select: {
      id: true,
      currency: true,
      amountCents: true,
      status: true,
      createdAt: true,
    },
  });

  return NextResponse.json({
    sessionId,
    webhookReceived: Boolean(event),
    eventType: event?.eventType ?? null,
    credited: Boolean(ledgerTx),
    transaction: ledgerTx
      ? {
          id: ledgerTx.id,
          currency: ledgerTx.currency,
          amountCents: ledgerTx.amountCents.toString(),
          status: ledgerTx.status,
          createdAt: ledgerTx.createdAt.toISOString(),
        }
      : null,
  });
}
