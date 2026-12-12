import { Currency, LedgerTransactionType, Prisma } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { formatMinorUnits, sanitizeCsvCell } from "@/lib/money";
import { prisma } from "@/lib/prisma";
import { requireAuthenticatedUser } from "@/lib/session";

export async function GET(request: NextRequest) {
  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const sp = request.nextUrl.searchParams;
  const search = sp.get("q")?.trim() ?? "";
  const accountId = sp.get("accountId")?.trim() || undefined;
  const currencyParam = sp.get("currency")?.trim().toUpperCase();
  const typeParam = sp.get("type")?.trim().toUpperCase();
  const dateFrom = sp.get("dateFrom")?.trim();
  const dateTo = sp.get("dateTo")?.trim();
  const minAmountCents = sp.get("minAmountCents")?.trim();
  const maxAmountCents = sp.get("maxAmountCents")?.trim();
  const format = sp.get("format")?.trim().toLowerCase() ?? "json";

  const page = Math.max(1, Number.parseInt(sp.get("page") ?? "1", 10) || 1);
  const pageSize = Math.min(100, Math.max(1, Number.parseInt(sp.get("pageSize") ?? "15", 10) || 15));

  const userAccounts = await prisma.bankAccount.findMany({
    where: { userId: auth.session.user.id, isSystem: false },
    select: { id: true, iban: true, currency: true },
  });
  const accountIds = userAccounts.map((a) => a.id);

  if (accountIds.length === 0) {
    return NextResponse.json({ items: [], total: 0, page, pageSize, totalPages: 1 });
  }

  const scopedAccountIds = accountId && accountIds.includes(accountId) ? [accountId] : accountIds;
  const txnWhere: Prisma.LedgerTransactionWhereInput = {};

  if (currencyParam && ["EUR", "USD", "GBP"].includes(currencyParam)) {
    txnWhere.currency = currencyParam as Currency;
  }
  if (typeParam && ["TOPUP", "INTERNAL_TRANSFER", "FEE", "ADMIN_ADJUSTMENT"].includes(typeParam)) {
    txnWhere.type = typeParam as LedgerTransactionType;
  }
  if (dateFrom || dateTo) {
    txnWhere.createdAt = {};
    if (dateFrom) {
      const fromDate = new Date(dateFrom);
      if (!Number.isNaN(fromDate.getTime())) txnWhere.createdAt.gte = fromDate;
    }
    if (dateTo) {
      const toDate = new Date(dateTo);
      if (!Number.isNaN(toDate.getTime())) {
        toDate.setHours(23, 59, 59, 999);
        txnWhere.createdAt.lte = toDate;
      }
    }
  }
  if (minAmountCents || maxAmountCents) {
    txnWhere.amountCents = {};
    if (minAmountCents && /^\d+$/.test(minAmountCents)) {
      txnWhere.amountCents.gte = BigInt(minAmountCents);
    }
    if (maxAmountCents && /^\d+$/.test(maxAmountCents)) {
      txnWhere.amountCents.lte = BigInt(maxAmountCents);
    }
  }
  if (search) {
    txnWhere.OR = [
      { reference: { contains: search, mode: "insensitive" } },
      { idempotencyKey: { contains: search, mode: "insensitive" } },
    ];
  }

  const entryWhere: Prisma.LedgerEntryWhereInput = {
    accountId: { in: scopedAccountIds },
    transaction: txnWhere,
  };

  if (format === "csv") {
    const allEntries = await prisma.ledgerEntry.findMany({
      where: entryWhere,
      orderBy: { createdAt: "desc" },
      take: 5000,
      include: {
        account: { select: { iban: true, currency: true } },
        transaction: true,
      },
    });

    const header = [
      "Date",
      "TransactionID",
      "AccountIBAN",
      "Direction",
      "Type",
      "Status",
      "Currency",
      "AmountCents",
      "FormattedAmount",
      "BalanceAfterCents",
      "Reference",
    ].join(",");

    const lines = allEntries.map((row) =>
      [
        row.createdAt.toISOString(),
        row.transaction.id,
        row.account.iban,
        row.direction,
        row.transaction.type,
        row.transaction.status,
        row.transaction.currency,
        row.amountCents.toString(),
        formatMinorUnits(
          row.direction === "DEBIT" ? -row.amountCents : row.amountCents,
          row.transaction.currency,
          auth.session.user.preferredLocale
        ),
        row.balanceAfterCents.toString(),
        row.transaction.reference,
      ]
        .map(sanitizeCsvCell)
        .join(",")
    );

    const csvBody = [header, ...lines].join("\r\n");
    return new NextResponse(csvBody, {
      status: 200,
      headers: {
        "Content-Type": "text/csv; charset=utf-8",
        "Content-Disposition": `attachment; filename="novabank-transactions-${new Date().toISOString().slice(0, 10)}.csv"`,
      },
    });
  }

  const [total, rows] = await Promise.all([
    prisma.ledgerEntry.count({ where: entryWhere }),
    prisma.ledgerEntry.findMany({
      where: entryWhere,
      orderBy: { createdAt: "desc" },
      skip: (page - 1) * pageSize,
      take: pageSize,
      include: {
        account: { select: { id: true, iban: true, currency: true } },
        transaction: true,
      },
    }),
  ]);

  return NextResponse.json({
    items: rows.map((row) => ({
      entryId: row.id,
      transactionId: row.transaction.id,
      accountId: row.account.id,
      accountIban: row.account.iban,
      direction: row.direction,
      type: row.transaction.type,
      status: row.transaction.status,
      currency: row.transaction.currency,
      amountCents: row.amountCents.toString(),
      balanceAfterCents: row.balanceAfterCents.toString(),
      reference: row.transaction.reference,
      flaggedForReview: row.transaction.flaggedForReview,
      metadata: row.transaction.metadata,
      createdAt: row.createdAt.toISOString(),
    })),
    total,
    page,
    pageSize,
    totalPages: Math.max(1, Math.ceil(total / pageSize)),
  });
}
