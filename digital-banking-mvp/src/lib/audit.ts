import { AuditSeverity, Prisma } from "@prisma/client";
import { prisma } from "./prisma";
import { sha256Hex } from "./crypto";

export interface AuditLogInput {
  actorUserId?: string | null;
  targetUserId?: string | null;
  action: string;
  severity?: AuditSeverity;
  ipAddress?: string | null;
  userAgent?: string | null;
  metadata?: Record<string, unknown>;
}

type DbClient = Prisma.TransactionClient | typeof prisma;

export async function writeAuditLog(input: AuditLogInput, db: DbClient = prisma): Promise<void> {
  const latest = await db.auditLog.findFirst({
    orderBy: { createdAt: "desc" },
    select: { integrityHash: true },
  });

  const previousHash = latest?.integrityHash ?? "GENESIS";
  const timestamp = new Date();
  const canonicalPayload = JSON.stringify({
    previousHash,
    actorUserId: input.actorUserId ?? null,
    targetUserId: input.targetUserId ?? null,
    action: input.action,
    severity: input.severity ?? "INFO",
    ipAddress: input.ipAddress ?? null,
    metadata: input.metadata ?? null,
    timestamp: timestamp.toISOString(),
  });

  const integrityHash = sha256Hex(canonicalPayload);

  await db.auditLog.create({
    data: {
      actorUserId: input.actorUserId ?? null,
      targetUserId: input.targetUserId ?? null,
      action: input.action,
      severity: input.severity ?? AuditSeverity.INFO,
      ipAddress: input.ipAddress ?? null,
      userAgent: input.userAgent?.slice(0, 255) ?? null,
      metadata: (input.metadata as Prisma.InputJsonValue | undefined) ?? undefined,
      previousHash,
      integrityHash,
      createdAt: timestamp,
    },
  });
}
