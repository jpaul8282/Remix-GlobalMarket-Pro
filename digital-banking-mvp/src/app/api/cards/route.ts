import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { virtualCardPatchSchema } from "@/lib/validators/banking";

export async function GET(request: NextRequest) {
  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const cards = await prisma.virtualCard.findMany({
    where: { userId: auth.session.user.id },
    include: { account: { select: { iban: true, currency: true } } },
    orderBy: { createdAt: "asc" },
  });

  return NextResponse.json({
    cards: cards.map((card) => ({
      id: card.id,
      accountId: card.accountId,
      accountIban: card.account.iban,
      currency: card.account.currency,
      last4: card.last4,
      cardholderName: card.cardholderName,
      expiryMonth: card.expiryMonth,
      expiryYear: card.expiryYear,
      isFrozen: card.isFrozen,
      monthlyLimitCents: card.monthlyLimitCents.toString(),
      spentThisMonthCents: card.spentThisMonthCents.toString(),
    })),
  });
}

export async function PATCH(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = virtualCardPatchSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json(
      { error: "Validation failed", details: parsed.error.flatten().fieldErrors },
      { status: 400 }
    );
  }

  const existing = await prisma.virtualCard.findFirst({
    where: { id: parsed.data.cardId, userId: auth.session.user.id },
  });
  if (!existing) {
    return NextResponse.json({ error: "Virtual card not found" }, { status: 404 });
  }

  const updated = await prisma.$transaction(async (tx) => {
    const card = await tx.virtualCard.update({
      where: { id: existing.id },
      data: {
        isFrozen: parsed.data.isFrozen ?? existing.isFrozen,
        monthlyLimitCents: parsed.data.monthlyLimitCents ?? existing.monthlyLimitCents,
      },
    });

    await writeAuditLog(
      {
        actorUserId: auth.session.user.id,
        targetUserId: auth.session.user.id,
        action:
          parsed.data.isFrozen !== undefined
            ? parsed.data.isFrozen
              ? "VIRTUAL_CARD_FROZEN"
              : "VIRTUAL_CARD_UNFROZEN"
            : "VIRTUAL_CARD_LIMIT_UPDATED",
        severity: AuditSeverity.INFO,
        ipAddress: getClientIp(request),
        userAgent: request.headers.get("user-agent") ?? undefined,
        metadata: {
          cardId: card.id,
          last4: card.last4,
          isFrozen: card.isFrozen,
          monthlyLimitCents: card.monthlyLimitCents.toString(),
        },
      },
      tx
    );

    return card;
  });

  return NextResponse.json({
    card: {
      id: updated.id,
      isFrozen: updated.isFrozen,
      monthlyLimitCents: updated.monthlyLimitCents.toString(),
      spentThisMonthCents: updated.spentThisMonthCents.toString(),
    },
  });
}
