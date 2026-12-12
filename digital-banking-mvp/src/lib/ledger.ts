import {
  AccountType,
  AuditSeverity,
  Currency,
  EntryDirection,
  LedgerTransactionStatus,
  LedgerTransactionType,
  Prisma,
} from "@prisma/client";
import { writeAuditLog } from "./audit";
import { decryptSensitiveString } from "./crypto";
import { normalizeIban } from "./iban";
import { prisma } from "./prisma";
import { STEP_UP_TTL_MS } from "./session";
import { verifyTotpCode } from "./totp";

export const STEP_UP_THRESHOLD_CENTS = 50_000n; // €500.00
export const HIGH_AMOUNT_FLAG_CENTS = 500_000n; // €5,000.00
export const VELOCITY_WINDOW_MS = 10 * 60 * 1000; // 10 minutes
export const VELOCITY_MAX_BEFORE_FLAG = 5; // > 5 transfers in 10 minutes triggers flag

export interface LedgerEntrySpec {
  accountId: string;
  direction: EntryDirection;
  amountCents: bigint;
}

export function validateBalancedEntries(entries: LedgerEntrySpec[]): {
  balanced: boolean;
  totalDebits: bigint;
  totalCredits: bigint;
} {
  if (entries.length < 2) {
    return { balanced: false, totalDebits: 0n, totalCredits: 0n };
  }
  let totalDebits = 0n;
  let totalCredits = 0n;
  for (const entry of entries) {
    if (entry.amountCents <= 0n) {
      return { balanced: false, totalDebits: 0n, totalCredits: 0n };
    }
    if (entry.direction === EntryDirection.DEBIT) {
      totalDebits += entry.amountCents;
    } else {
      totalCredits += entry.amountCents;
    }
  }
  return {
    balanced: totalDebits > 0n && totalDebits === totalCredits,
    totalDebits,
    totalCredits,
  };
}

export function evaluateTransactionFlags(
  amountCents: bigint,
  recentTransferCountInWindow: number
): { flaggedForReview: boolean; flagReason: string | null } {
  const reasons: string[] = [];
  if (amountCents > HIGH_AMOUNT_FLAG_CENTS) {
    reasons.push("AMOUNT_OVER_5000_EUR");
  }
  if (recentTransferCountInWindow >= VELOCITY_MAX_BEFORE_FLAG) {
    reasons.push("VELOCITY_OVER_5_IN_10M");
  }
  return {
    flaggedForReview: reasons.length > 0,
    flagReason: reasons.length > 0 ? reasons.join(",") : null,
  };
}

export class LedgerDomainError extends Error {
  public readonly statusCode: number;
  public readonly code: string;

  constructor(message: string, statusCode = 400, code = "LEDGER_ERROR") {
    super(message);
    this.statusCode = statusCode;
    this.code = code;
  }
}

interface LockedAccountRow {
  id: string;
  user_id: string | null;
  iban: string;
  currency: Currency;
  balance_cents: bigint;
  is_system: boolean;
  is_frozen: boolean;
}

export async function ensureSystemClearingAccount(
  currency: Currency,
  tx: Prisma.TransactionClient
): Promise<string> {
  const clearingIban = `SYSTEM_STRIPE_CLEARING_${currency}`;
  const existing = await tx.bankAccount.findUnique({
    where: { iban: clearingIban },
    select: { id: true },
  });
  if (existing) return existing.id;

  const created = await tx.bankAccount.create({
    data: {
      userId: null,
      iban: clearingIban,
      currency,
      accountType: AccountType.SYSTEM_CLEARING,
      balanceCents: 0n,
      isSystem: true,
      isFrozen: false,
    },
    select: { id: true },
  });
  return created.id;
}

export async function executeInternalTransfer(params: {
  actorUserId: string;
  sessionId: string;
  lastStepUpAt: Date | null;
  fromAccountId: string;
  recipientIban: string;
  amountCents: bigint;
  reference: string;
  idempotencyKey: string;
  stepUpTotpCode?: string;
  ipAddress?: string;
  userAgent?: string;
}) {
  const normalizedIban = normalizeIban(params.recipientIban);
  if (params.amountCents <= 0n) {
    throw new LedgerDomainError("Transfer amount must be positive", 400, "INVALID_AMOUNT");
  }

  // Idempotency short-circuit before taking locks
  const existingTxn = await prisma.ledgerTransaction.findUnique({
    where: { idempotencyKey: params.idempotencyKey },
    include: { entries: true },
  });

  if (existingTxn) {
    if (existingTxn.initiatorUserId !== params.actorUserId) {
      throw new LedgerDomainError("Idempotency key conflict", 409, "IDEMPOTENCY_CONFLICT");
    }
    return {
      transaction: existingTxn,
      idempotentReplay: true,
    };
  }

  // Step-up 2FA enforcement for transfers above €500.00 (50,000 cents)
  if (params.amountCents > STEP_UP_THRESHOLD_CENTS) {
    const actor = await prisma.user.findUnique({
      where: { id: params.actorUserId },
      select: { totpEnabled: true, totpSecretEncrypted: true },
    });

    if (!actor?.totpEnabled || !actor.totpSecretEncrypted) {
      throw new LedgerDomainError(
        "Enable TOTP 2FA in security settings before sending transfers above €500.00.",
        403,
        "TOTP_SETUP_REQUIRED"
      );
    }

    const stepUpFresh =
      params.lastStepUpAt && Date.now() - params.lastStepUpAt.getTime() <= STEP_UP_TTL_MS;

    if (!stepUpFresh) {
      if (!params.stepUpTotpCode) {
        throw new LedgerDomainError(
          "Step-up 2FA verification required for transfers above €500.00.",
          403,
          "STEP_UP_2FA_REQUIRED"
        );
      }
      const secret = decryptSensitiveString(actor.totpSecretEncrypted);
      if (!verifyTotpCode(secret, params.stepUpTotpCode)) {
        await writeAuditLog({
          actorUserId: params.actorUserId,
          targetUserId: params.actorUserId,
          action: "TRANSFER_STEP_UP_FAILED",
          severity: AuditSeverity.WARN,
          ipAddress: params.ipAddress,
          userAgent: params.userAgent,
          metadata: { amountCents: params.amountCents.toString() },
        });
        throw new LedgerDomainError("Invalid 2FA verification code", 401, "INVALID_STEP_UP_CODE");
      }

      await prisma.session.update({
        where: { id: params.sessionId },
        data: { twoFactorVerified: true, lastStepUpAt: new Date() },
      });
    }
  }

  const destinationLookup = await prisma.bankAccount.findUnique({
    where: { iban: normalizedIban },
    select: { id: true, isSystem: true },
  });

  if (!destinationLookup || destinationLookup.isSystem) {
    throw new LedgerDomainError("Recipient IBAN not found in internal ledger", 404, "IBAN_NOT_FOUND");
  }

  if (destinationLookup.id === params.fromAccountId) {
    throw new LedgerDomainError("Cannot transfer to the same account", 400, "SAME_ACCOUNT");
  }

  // Execute balanced double-entry posting inside a serializable transaction with FOR UPDATE row locks
  const result = await prisma.$transaction(
    async (tx) => {
      // Deterministic lock ordering prevents deadlocks when concurrent transfers occur
      const lockIds = [params.fromAccountId, destinationLookup.id].sort();
      const lockedRows = await tx.$queryRaw<LockedAccountRow[]>`
        SELECT id, user_id, iban, currency, balance_cents, is_system, is_frozen
        FROM bank_accounts
        WHERE id IN (${lockIds[0]}, ${lockIds[1]})
        ORDER BY id ASC
        FOR UPDATE
      `;

      const sourceAccount = lockedRows.find((r) => r.id === params.fromAccountId);
      const destAccount = lockedRows.find((r) => r.id === destinationLookup.id);

      if (!sourceAccount || sourceAccount.user_id !== params.actorUserId) {
        throw new LedgerDomainError("Source account not found or access denied", 403, "FORBIDDEN_ACCOUNT");
      }
      if (!destAccount || destAccount.is_system) {
        throw new LedgerDomainError("Destination account unavailable", 404, "DEST_UNAVAILABLE");
      }
      if (sourceAccount.is_frozen || destAccount.is_frozen) {
        throw new LedgerDomainError(
          "Transfer blocked: one of the accounts is currently frozen",
          403,
          "ACCOUNT_FROZEN"
        );
      }
      if (sourceAccount.currency !== destAccount.currency) {
        throw new LedgerDomainError(
          `Currency mismatch: cannot transfer ${sourceAccount.currency} into a ${destAccount.currency} account`,
          400,
          "CURRENCY_MISMATCH"
        );
      }
      if (sourceAccount.balance_cents < params.amountCents) {
        throw new LedgerDomainError("Insufficient available funds", 422, "INSUFFICIENT_FUNDS");
      }

      const [sourceOwner, destOwner] = await Promise.all([
        tx.user.findUnique({ where: { id: params.actorUserId }, select: { isFrozen: true } }),
        destAccount.user_id
          ? tx.user.findUnique({ where: { id: destAccount.user_id }, select: { isFrozen: true, fullName: true } })
          : null,
      ]);

      if (sourceOwner?.isFrozen || destOwner?.isFrozen) {
        throw new LedgerDomainError("Account holder profile is frozen", 403, "USER_FROZEN");
      }

      const windowStart = new Date(Date.now() - VELOCITY_WINDOW_MS);
      const recentCount = await tx.ledgerTransaction.count({
        where: {
          initiatorUserId: params.actorUserId,
          type: LedgerTransactionType.INTERNAL_TRANSFER,
          createdAt: { gte: windowStart },
        },
      });

      const flags = evaluateTransactionFlags(params.amountCents, recentCount);
      const entriesSpec: LedgerEntrySpec[] = [
        { accountId: sourceAccount.id, direction: EntryDirection.DEBIT, amountCents: params.amountCents },
        { accountId: destAccount.id, direction: EntryDirection.CREDIT, amountCents: params.amountCents },
      ];

      if (!validateBalancedEntries(entriesSpec).balanced) {
        throw new LedgerDomainError("Unbalanced double-entry ledger invariant violation", 500, "UNBALANCED");
      }

      const nextSourceBalance = sourceAccount.balance_cents - params.amountCents;
      const nextDestBalance = destAccount.balance_cents + params.amountCents;

      await tx.bankAccount.update({
        where: { id: sourceAccount.id },
        data: { balanceCents: nextSourceBalance },
      });

      await tx.bankAccount.update({
        where: { id: destAccount.id },
        data: { balanceCents: nextDestBalance },
      });

      const createdTxn = await tx.ledgerTransaction.create({
        data: {
          idempotencyKey: params.idempotencyKey,
          type: LedgerTransactionType.INTERNAL_TRANSFER,
          status: LedgerTransactionStatus.POSTED,
          currency: sourceAccount.currency,
          amountCents: params.amountCents,
          initiatorUserId: params.actorUserId,
          reference: params.reference,
          flaggedForReview: flags.flaggedForReview,
          flagReason: flags.flagReason,
          metadata: {
            fromIban: sourceAccount.iban,
            toIban: destAccount.iban,
            recipientName: destOwner?.fullName ?? "Internal Account",
          },
          entries: {
            create: [
              {
                accountId: sourceAccount.id,
                direction: EntryDirection.DEBIT,
                amountCents: params.amountCents,
                balanceAfterCents: nextSourceBalance,
              },
              {
                accountId: destAccount.id,
                direction: EntryDirection.CREDIT,
                amountCents: params.amountCents,
                balanceAfterCents: nextDestBalance,
              },
            ],
          },
        },
        include: { entries: true },
      });

      await writeAuditLog(
        {
          actorUserId: params.actorUserId,
          targetUserId: destAccount.user_id,
          action: flags.flaggedForReview ? "TRANSFER_POSTED_FLAGGED" : "TRANSFER_POSTED",
          severity: flags.flaggedForReview ? AuditSeverity.WARN : AuditSeverity.INFO,
          ipAddress: params.ipAddress,
          userAgent: params.userAgent,
          metadata: {
            transactionId: createdTxn.id,
            currency: sourceAccount.currency,
            amountCents: params.amountCents.toString(),
            fromIban: sourceAccount.iban,
            toIban: destAccount.iban,
            flagReason: flags.flagReason,
          },
        },
        tx
      );

      return { transaction: createdTxn, idempotentReplay: false };
    },
    { isolationLevel: Prisma.TransactionIsolationLevel.Serializable }
  );

  return result;
}

export async function postVerifiedStripeTopUp(
  params: {
    targetAccountId: string;
    userId: string;
    currency: Currency;
    amountCents: bigint;
    idempotencyKey: string;
    checkoutSessionId: string;
    paymentIntentId?: string | null;
    paymentMethodType?: string | null;
  },
  tx: Prisma.TransactionClient
) {
  if (params.amountCents <= 0n) {
    throw new LedgerDomainError("Top-up amount must be positive", 400, "INVALID_AMOUNT");
  }

  const existing = await tx.ledgerTransaction.findUnique({
    where: { idempotencyKey: params.idempotencyKey },
    include: { entries: true },
  });
  if (existing) {
    return { transaction: existing, alreadyPosted: true };
  }

  const clearingAccountId = await ensureSystemClearingAccount(params.currency, tx);
  const lockIds = [clearingAccountId, params.targetAccountId].sort();
  const locked = await tx.$queryRaw<LockedAccountRow[]>`
    SELECT id, user_id, iban, currency, balance_cents, is_system, is_frozen
    FROM bank_accounts
    WHERE id IN (${lockIds[0]}, ${lockIds[1]})
    ORDER BY id ASC
    FOR UPDATE
  `;

  const clearing = locked.find((r) => r.id === clearingAccountId);
  const customerAcc = locked.find((r) => r.id === params.targetAccountId);
  if (!clearing || !customerAcc || customerAcc.user_id !== params.userId) {
    throw new LedgerDomainError("Top-up target account mismatch", 404, "ACCOUNT_NOT_FOUND");
  }
  if (customerAcc.currency !== params.currency) {
    throw new LedgerDomainError("Top-up currency mismatch", 400, "CURRENCY_MISMATCH");
  }

  const nextClearingBalance = clearing.balance_cents - params.amountCents;
  const nextCustomerBalance = customerAcc.balance_cents + params.amountCents;

  await tx.bankAccount.update({
    where: { id: clearing.id },
    data: { balanceCents: nextClearingBalance },
  });
  await tx.bankAccount.update({
    where: { id: customerAcc.id },
    data: { balanceCents: nextCustomerBalance },
  });

  const flagged = params.amountCents > HIGH_AMOUNT_FLAG_CENTS;
  const createdTxn = await tx.ledgerTransaction.create({
    data: {
      idempotencyKey: params.idempotencyKey,
      type: LedgerTransactionType.TOPUP,
      status: LedgerTransactionStatus.POSTED,
      currency: params.currency,
      amountCents: params.amountCents,
      initiatorUserId: params.userId,
      reference: `Stripe Test Top-Up (${params.paymentMethodType ?? "card"})`,
      flaggedForReview: flagged,
      flagReason: flagged ? "AMOUNT_OVER_5000_EUR" : null,
      metadata: {
        checkoutSessionId: params.checkoutSessionId,
        paymentIntentId: params.paymentIntentId ?? null,
        paymentMethodType: params.paymentMethodType ?? null,
        toIban: customerAcc.iban,
      },
      entries: {
        create: [
          {
            accountId: clearing.id,
            direction: EntryDirection.DEBIT,
            amountCents: params.amountCents,
            balanceAfterCents: nextClearingBalance,
          },
          {
            accountId: customerAcc.id,
            direction: EntryDirection.CREDIT,
            amountCents: params.amountCents,
            balanceAfterCents: nextCustomerBalance,
          },
        ],
      },
    },
    include: { entries: true },
  });

  await writeAuditLog(
    {
      actorUserId: params.userId,
      targetUserId: params.userId,
      action: "STRIPE_TOPUP_POSTED",
      severity: flagged ? AuditSeverity.WARN : AuditSeverity.INFO,
      metadata: {
        transactionId: createdTxn.id,
        currency: params.currency,
        amountCents: params.amountCents.toString(),
        checkoutSessionId: params.checkoutSessionId,
      },
    },
    tx
  );

  return { transaction: createdTxn, alreadyPosted: false };
}
