import { AuditSeverity, UserRole } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { z } from "zod";
import { writeAuditLog } from "@/lib/audit";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAdminUser } from "@/lib/session";

const freezeSchema = z.object({
  freeze: z.boolean(),
  reason: z.string().trim().max(240).optional().default(""),
});

export async function GET(request: NextRequest) {
  const auth = await requireAdminUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const [users, flaggedTransactions, auditLogs] = await Promise.all([
    prisma.user.findMany({
      where: { gdprDeletedAt: null },
      orderBy: { createdAt: "asc" },
      select: {
        id: true,
        email: true,
        fullName: true,
        role: true,
        totpEnabled: true,
        isFrozen: true,
        failedLoginAttempts: true,
        lockedUntil: true,
        createdAt: true,
        accounts: {
          where: { isSystem: false },
          select: {
            id: true,
            iban: true,
            currency: true,
            accountType: true,
            balanceCents: true,
            isFrozen: true,
          },
        },
      },
    }),
    prisma.ledgerTransaction.findMany({
      where: { flaggedForReview: true },
      orderBy: { createdAt: "desc" },
      take: 100,
      include: {
        initiator: { select: { id: true, email: true, fullName: true } },
      },
    }),
    prisma.auditLog.findMany({
      orderBy: { createdAt: "desc" },
      take: 100,
      include: {
        actor: { select: { email: true } },
        target: { select: { email: true } },
      },
    }),
  ]);

  return NextResponse.json({
    users: users.map((u) => ({
      ...u,
      lockedUntil: u.lockedUntil?.toISOString() ?? null,
      createdAt: u.createdAt.toISOString(),
      accounts: u.accounts.map((a) => ({
        ...a,
        balanceCents: a.balanceCents.toString(),
      })),
    })),
    flaggedTransactions: flaggedTransactions.map((t) => ({
      id: t.id,
      type: t.type,
      status: t.status,
      currency: t.currency,
      amountCents: t.amountCents.toString(),
      reference: t.reference,
      flagReason: t.flagReason,
      metadata: t.metadata,
      initiator: t.initiator,
      createdAt: t.createdAt.toISOString(),
    })),
    auditLogs: auditLogs.map((l) => ({
      id: l.id,
      action: l.action,
      severity: l.severity,
      actorEmail: l.actor?.email ?? null,
      targetEmail: l.target?.email ?? null,
      ipAddress: l.ipAddress,
      metadata: l.metadata,
      integrityHash: l.integrityHash,
      createdAt: l.createdAt.toISOString(),
    })),
  });
}

export async function PATCH(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAdminUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const userId = request.nextUrl.searchParams.get("userId")?.trim();
  if (!userId) {
    return NextResponse.json({ error: "userId query param is required" }, { status: 400 });
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = freezeSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400 });
  }

  if (userId === auth.session.user.id) {
    return NextResponse.json({ error: "Admins cannot freeze their own profile" }, { status: 400 });
  }

  const target = await prisma.user.findUnique({ where: { id: userId }, select: { id: true, role: true } });
  if (!target) {
    return NextResponse.json({ error: "Target user not found" }, { status: 404 });
  }
  if (target.role === UserRole.ADMIN) {
    return NextResponse.json({ error: "Cannot freeze another administrator" }, { status: 403 });
  }

  await prisma.$transaction(async (tx) => {
    await tx.user.update({
      where: { id: userId },
      data: { isFrozen: parsed.data.freeze },
    });
    await tx.bankAccount.updateMany({
      where: { userId, isSystem: false },
      data: { isFrozen: parsed.data.freeze },
    });
    if (parsed.data.freeze) {
      await tx.session.deleteMany({ where: { userId } });
    }
    await writeAuditLog(
      {
        actorUserId: auth.session.user.id,
        targetUserId: userId,
        action: parsed.data.freeze ? "ADMIN_ACCOUNT_FROZEN" : "ADMIN_ACCOUNT_UNFROZEN",
        severity: parsed.data.freeze ? AuditSeverity.CRITICAL : AuditSeverity.INFO,
        ipAddress: getClientIp(request),
        userAgent: request.headers.get("user-agent") ?? undefined,
        metadata: { reason: parsed.data.reason || "Compliance review" },
      },
      tx
    );
  });

  return NextResponse.json({ ok: true, userId, isFrozen: parsed.data.freeze });
}
