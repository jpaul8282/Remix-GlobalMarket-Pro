import {
  AccountType,
  AuditSeverity,
  Currency,
  EntryDirection,
  LedgerTransactionStatus,
  LedgerTransactionType,
  LocalePreference,
  PrismaClient,
  UserRole,
} from "@prisma/client";
import argon2 from "argon2";
import crypto from "crypto";

const prisma = new PrismaClient();

function ibanMod97(iban: string): number {
  const clean = iban.replace(/\s+/g, "").toUpperCase();
  const rearranged = clean.slice(4) + clean.slice(0, 4);
  let rem = 0;
  for (const ch of rearranged) {
    const exp = ch >= "A" && ch <= "Z" ? (ch.charCodeAt(0) - 55).toString() : ch;
    for (const d of exp) {
      rem = (rem * 10 + Number(d)) % 97;
    }
  }
  return rem;
}

function makeNlIban(accountTenDigits: string): string {
  const base = `NL00NVBK${accountTenDigits}`;
  const check = (98 - ibanMod97(base)).toString().padStart(2, "0");
  return `NL${check}NVBK${accountTenDigits}`;
}

async function main() {
  const existingUsers = await prisma.user.count();
  if (existingUsers > 0) {
    console.log("Database already seeded — skipping.");
    return;
  }

  const demoPassRaw = process.env.SEED_DEMO_PASSWORD || "DemoBank2026!";
  const adminPassRaw = process.env.ADMIN_BOOTSTRAP_PASSWORD || "AdminDemo2026!";

  const [demoHash, adminHash] = await Promise.all([
    argon2.hash(demoPassRaw, { type: argon2.argon2id, memoryCost: 65536, timeCost: 3 }),
    argon2.hash(adminPassRaw, { type: argon2.argon2id, memoryCost: 65536, timeCost: 3 }),
  ]);

  const clearingEur = await prisma.bankAccount.create({
    data: {
      iban: "SYSTEM_STRIPE_CLEARING_EUR",
      currency: Currency.EUR,
      accountType: AccountType.SYSTEM_CLEARING,
      balanceCents: 0n,
      isSystem: true,
    },
  });

  const alice = await prisma.user.create({
    data: {
      email: "alice@novabank.demo",
      passwordHash: demoHash,
      fullName: "Alice van Dijk",
      role: UserRole.CUSTOMER,
      preferredLocale: LocalePreference.NL,
    },
  });

  const bram = await prisma.user.create({
    data: {
      email: "bram@novabank.demo",
      passwordHash: demoHash,
      fullName: "Bram Vermeer",
      role: UserRole.CUSTOMER,
      preferredLocale: LocalePreference.EN,
    },
  });

  const claire = await prisma.user.create({
    data: {
      email: "claire@novabank.demo",
      passwordHash: demoHash,
      fullName: "Claire Bakker",
      role: UserRole.CUSTOMER,
      preferredLocale: LocalePreference.EN,
    },
  });

  const admin = await prisma.user.create({
    data: {
      email: "admin@novabank.demo",
      passwordHash: adminHash,
      fullName: "Compliance Officer",
      role: UserRole.ADMIN,
      preferredLocale: LocalePreference.EN,
    },
  });

  const aliceEur = await prisma.bankAccount.create({
    data: { userId: alice.id, iban: makeNlIban("1000000001"), currency: Currency.EUR, balanceCents: 0n },
  });
  await prisma.bankAccount.create({
    data: { userId: alice.id, iban: makeNlIban("1000000002"), currency: Currency.USD, accountType: AccountType.SUB_ACCOUNT, balanceCents: 125000n },
  });

  const bramEur = await prisma.bankAccount.create({
    data: { userId: bram.id, iban: makeNlIban("2000000001"), currency: Currency.EUR, balanceCents: 0n },
  });
  await prisma.bankAccount.create({
    data: { userId: bram.id, iban: makeNlIban("2000000002"), currency: Currency.GBP, accountType: AccountType.SUB_ACCOUNT, balanceCents: 85000n },
  });

  const claireEur = await prisma.bankAccount.create({
    data: { userId: claire.id, iban: makeNlIban("3000000001"), currency: Currency.EUR, balanceCents: 0n },
  });

  for (const [idx, uAcc] of [
    [alice, aliceEur],
    [bram, bramEur],
    [claire, claireEur],
  ] as const) {
    await prisma.virtualCard.create({
      data: {
        userId: idx.id,
        accountId: uAcc.id,
        last4: String(4100 + Math.floor(Math.random() * 800)),
        cardholderName: idx.fullName.toUpperCase(),
        expiryMonth: 12,
        expiryYear: 2029,
        monthlyLimitCents: 300000n,
        spentThisMonthCents: 42000n,
      },
    });
  }

  const balances = new Map<string, bigint>([
    [clearingEur.id, 0n],
    [aliceEur.id, 0n],
    [bramEur.id, 0n],
    [claireEur.id, 0n],
  ]);

  async function postSeedEntry(opts: {
    daysAgo: number;
    type: LedgerTransactionType;
    fromId: string;
    toId: string;
    initiatorUserId: string;
    amountCents: bigint;
    reference: string;
    flagged?: boolean;
    flagReason?: string;
  }) {
    const createdAt = new Date(Date.now() - opts.daysAgo * 24 * 60 * 60 * 1000);
    const nextFrom = (balances.get(opts.fromId) ?? 0n) - opts.amountCents;
    const nextTo = (balances.get(opts.toId) ?? 0n) + opts.amountCents;
    balances.set(opts.fromId, nextFrom);
    balances.set(opts.toId, nextTo);

    await prisma.ledgerTransaction.create({
      data: {
        idempotencyKey: `seed_${crypto.randomUUID()}`,
        type: opts.type,
        status: LedgerTransactionStatus.POSTED,
        currency: Currency.EUR,
        amountCents: opts.amountCents,
        initiatorUserId: opts.initiatorUserId,
        reference: opts.reference,
        flaggedForReview: opts.flagged ?? false,
        flagReason: opts.flagReason ?? null,
        createdAt,
        entries: {
          create: [
            { accountId: opts.fromId, direction: EntryDirection.DEBIT, amountCents: opts.amountCents, balanceAfterCents: nextFrom, createdAt },
            { accountId: opts.toId, direction: EntryDirection.CREDIT, amountCents: opts.amountCents, balanceAfterCents: nextTo, createdAt },
          ],
        },
      },
    });
  }

  // 3 months of balanced top-ups and transfers across the 3 demo users
  await postSeedEntry({ daysAgo: 88, type: LedgerTransactionType.TOPUP, fromId: clearingEur.id, toId: aliceEur.id, initiatorUserId: alice.id, amountCents: 450000n, reference: "Stripe iDEAL Top-Up (Month -3)" });
  await postSeedEntry({ daysAgo: 85, type: LedgerTransactionType.TOPUP, fromId: clearingEur.id, toId: bramEur.id, initiatorUserId: bram.id, amountCents: 380000n, reference: "Stripe Card Top-Up (Month -3)" });
  await postSeedEntry({ daysAgo: 80, type: LedgerTransactionType.TOPUP, fromId: clearingEur.id, toId: claireEur.id, initiatorUserId: claire.id, amountCents: 290000n, reference: "Stripe SEPA Top-Up (Month -3)" });
  await postSeedEntry({ daysAgo: 72, type: LedgerTransactionType.INTERNAL_TRANSFER, fromId: aliceEur.id, toId: bramEur.id, initiatorUserId: alice.id, amountCents: 45000n, reference: "Studio Rent Share" });
  await postSeedEntry({ daysAgo: 61, type: LedgerTransactionType.INTERNAL_TRANSFER, fromId: bramEur.id, toId: claireEur.id, initiatorUserId: bram.id, amountCents: 18500n, reference: "Design Sprint" });
  await postSeedEntry({ daysAgo: 47, type: LedgerTransactionType.TOPUP, fromId: clearingEur.id, toId: aliceEur.id, initiatorUserId: alice.id, amountCents: 720000n, reference: "Stripe iDEAL Top-Up (Month -2)", flagged: true, flagReason: "AMOUNT_OVER_5000_EUR" });
  await postSeedEntry({ daysAgo: 38, type: LedgerTransactionType.INTERNAL_TRANSFER, fromId: claireEur.id, toId: aliceEur.id, initiatorUserId: claire.id, amountCents: 32000n, reference: "Equipment Reimbursement" });
  await postSeedEntry({ daysAgo: 21, type: LedgerTransactionType.INTERNAL_TRANSFER, fromId: aliceEur.id, toId: claireEur.id, initiatorUserId: alice.id, amountCents: 620000n, reference: "B2B Retainer Settlement", flagged: true, flagReason: "AMOUNT_OVER_5000_EUR" });
  await postSeedEntry({ daysAgo: 9, type: LedgerTransactionType.TOPUP, fromId: clearingEur.id, toId: bramEur.id, initiatorUserId: bram.id, amountCents: 210000n, reference: "Stripe iDEAL Top-Up (Current Month)" });
  await postSeedEntry({ daysAgo: 3, type: LedgerTransactionType.INTERNAL_TRANSFER, fromId: bramEur.id, toId: aliceEur.id, initiatorUserId: bram.id, amountCents: 24500n, reference: "Cloud Hosting Split" });

  for (const [accountId, bal] of balances.entries()) {
    await prisma.bankAccount.update({ where: { id: accountId }, data: { balanceCents: bal } });
  }

  await prisma.auditLog.create({
    data: {
      actorUserId: admin.id,
      targetUserId: alice.id,
      action: "DATABASE_SEEDED_DEMO_LEDGER",
      severity: AuditSeverity.INFO,
      previousHash: "GENESIS",
      integrityHash: crypto.createHash("sha256").update("SEED_GENESIS").digest("hex"),
      metadata: { demoUsers: 3, monthsOfHistory: 3 },
    },
  });

  console.log("Seeded 3 demo customers + 1 admin with 3 months of balanced double-entry transactions.");
}

main()
  .catch((err) => {
    console.error(err);
    process.exit(1);
  })
  .finally(async () => {
    await prisma.$disconnect();
  });
