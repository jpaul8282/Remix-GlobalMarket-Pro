import { AccountType, AuditSeverity, Currency } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { generateDemoDutchIban } from "@/lib/iban";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { createSubAccountSchema } from "@/lib/validators/banking";

export async function GET(request: NextRequest) {
  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const accounts = await prisma.bankAccount.findMany({
    where: { userId: auth.session.user.id, isSystem: false },
    orderBy: [{ accountType: "asc" }, { currency: "asc" }],
  });

  return NextResponse.json({
    accounts: accounts.map((acc) => ({
      id: acc.id,
      iban: acc.iban,
      currency: acc.currency,
      accountType: acc.accountType,
      balanceCents: acc.balanceCents.toString(),
      isFrozen: acc.isFrozen,
      createdAt: acc.createdAt.toISOString(),
    })),
  });
}

export async function POST(request: NextRequest) {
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

  const parsed = createSubAccountSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json(
      { error: "Only optional USD or GBP sub-accounts can be opened", details: parsed.error.flatten().fieldErrors },
      { status: 400 }
    );
  }

  const targetCurrency = parsed.data.currency as Currency;
  const existing = await prisma.bankAccount.findFirst({
    where: { userId: auth.session.user.id, currency: targetCurrency },
    select: { id: true },
  });
  if (existing) {
    return NextResponse.json(
      { error: `You already hold a ${targetCurrency} account` },
      { status: 409 }
    );
  }

  const iban = generateDemoDutchIban("NVBK");
  const created = await prisma.$transaction(async (tx) => {
    const account = await tx.bankAccount.create({
      data: {
        userId: auth.session.user.id,
        iban,
        currency: targetCurrency,
        accountType: AccountType.SUB_ACCOUNT,
        balanceCents: 0n,
      },
    });

    await writeAuditLog(
      {
        actorUserId: auth.session.user.id,
        targetUserId: auth.session.user.id,
        action: "SUB_ACCOUNT_CREATED",
        severity: AuditSeverity.INFO,
        ipAddress: getClientIp(request),
        userAgent: request.headers.get("user-agent") ?? undefined,
        metadata: { currency: targetCurrency, iban },
      },
      tx
    );
    return account;
  });

  return NextResponse.json(
    {
      account: {
        id: created.id,
        iban: created.iban,
        currency: created.currency,
        accountType: created.accountType,
        balanceCents: created.balanceCents.toString(),
        isFrozen: created.isFrozen,
        createdAt: created.createdAt.toISOString(),
      },
    },
    { status: 201 }
  );
}
