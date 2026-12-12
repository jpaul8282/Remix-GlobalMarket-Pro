import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { clearSessionCookie, requireAuthenticatedUser } from "@/lib/session";

export async function GET(request: NextRequest) {
  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const user = await prisma.user.findUnique({
    where: { id: auth.session.user.id },
    include: {
      accounts: true,
      virtualCards: true,
      initiatedTxns: { orderBy: { createdAt: "desc" }, take: 500 },
    },
  });

  if (!user) {
    return NextResponse.json({ error: "User not found" }, { status: 404 });
  }

  await writeAuditLog({
    actorUserId: user.id,
    targetUserId: user.id,
    action: "GDPR_DATA_EXPORTED",
    severity: AuditSeverity.INFO,
    ipAddress: getClientIp(request),
    userAgent: request.headers.get("user-agent") ?? undefined,
  });

  const payload = {
    exportedAt: new Date().toISOString(),
    profile: {
      id: user.id,
      email: user.email,
      fullName: user.fullName,
      role: user.role,
      preferredLocale: user.preferredLocale,
      totpEnabled: user.totpEnabled,
      createdAt: user.createdAt.toISOString(),
    },
    accounts: user.accounts.map((a) => ({
      iban: a.iban,
      currency: a.currency,
      balanceCents: a.balanceCents.toString(),
      createdAt: a.createdAt.toISOString(),
    })),
    virtualCards: user.virtualCards.map((c) => ({
      last4: c.last4,
      expiryMonth: c.expiryMonth,
      expiryYear: c.expiryYear,
      monthlyLimitCents: c.monthlyLimitCents.toString(),
      isFrozen: c.isFrozen,
    })),
    transactions: user.initiatedTxns.map((t) => ({
      id: t.id,
      type: t.type,
      currency: t.currency,
      amountCents: t.amountCents.toString(),
      reference: t.reference,
      createdAt: t.createdAt.toISOString(),
    })),
  };

  return new NextResponse(JSON.stringify(payload, null, 2), {
    status: 200,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Content-Disposition": `attachment; filename="novabank-gdpr-export-${user.id}.json"`,
    },
  });
}

export async function DELETE(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const nonZeroAccounts = await prisma.bankAccount.count({
    where: {
      userId: auth.session.user.id,
      balanceCents: { gt: 0n },
    },
  });

  if (nonZeroAccounts > 0) {
    return NextResponse.json(
      { error: "Transfer or withdraw remaining funds so all account balances equal €0.00 before GDPR deletion." },
      { status: 409 }
    );
  }

  const now = new Date();
  await prisma.$transaction(async (tx) => {
    await tx.user.update({
      where: { id: auth.session.user.id },
      data: {
        email: `erased+${auth.session.user.id}@redacted.invalid`,
        fullName: "GDPR Erased User",
        passwordHash: "REDACTED",
        totpSecretEncrypted: null,
        totpEnabled: false,
        isFrozen: true,
        gdprDeletedAt: now,
      },
    });
    await tx.session.deleteMany({ where: { userId: auth.session.user.id } });
    await writeAuditLog(
      {
        actorUserId: auth.session.user.id,
        targetUserId: auth.session.user.id,
        action: "GDPR_ACCOUNT_ANONYMIZED",
        severity: AuditSeverity.CRITICAL,
        ipAddress: getClientIp(request),
        userAgent: request.headers.get("user-agent") ?? undefined,
      },
      tx
    );
  });

  const response = NextResponse.json({ deleted: true, anonymizedAt: now.toISOString() });
  clearSessionCookie(response);
  return response;
}
