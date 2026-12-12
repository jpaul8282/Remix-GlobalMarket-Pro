import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { z } from "zod";
import { writeAuditLog } from "@/lib/audit";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAdminUser } from "@/lib/session";

const reviewFlagSchema = z.object({
  transactionId: z.string().trim().min(1),
  clearFlag: z.boolean().default(true),
  note: z.string().trim().max(240).optional().default(""),
});

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAdminUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = reviewFlagSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400 });
  }

  const existing = await prisma.ledgerTransaction.findUnique({
    where: { id: parsed.data.transactionId },
  });
  if (!existing) {
    return NextResponse.json({ error: "Transaction not found" }, { status: 404 });
  }

  await prisma.$transaction(async (tx) => {
    if (parsed.data.clearFlag) {
      await tx.ledgerTransaction.update({
        where: { id: existing.id },
        data: { flaggedForReview: false },
      });
    }

    await writeAuditLog(
      {
        actorUserId: auth.session.user.id,
        targetUserId: existing.initiatorUserId,
        action: "ADMIN_FLAGGED_TX_REVIEWED",
        severity: AuditSeverity.INFO,
        ipAddress: getClientIp(request),
        userAgent: request.headers.get("user-agent") ?? undefined,
        metadata: {
          transactionId: existing.id,
          cleared: parsed.data.clearFlag,
          previousReason: existing.flagReason,
          note: parsed.data.note,
        },
      },
      tx
    );
  });

  return NextResponse.json({ ok: true });
}
