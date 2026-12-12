import { AccountType, AuditSeverity, Currency, UserRole } from "@prisma/client";
import crypto from "crypto";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { hashPassword } from "@/lib/crypto";
import { generateDemoDutchIban } from "@/lib/iban";
import { prisma } from "@/lib/prisma";
import {
  attachCsrfCookie,
  checkRateLimit,
  CSRF_COOKIE_NAME,
  getClientIp,
  verifyCsrfAndOrigin,
} from "@/lib/security";
import { attachSessionCookie, createUserSession } from "@/lib/session";
import { registerSchema } from "@/lib/validators/auth";

async function generateUniqueIban(): Promise<string> {
  for (let attempt = 0; attempt < 5; attempt++) {
    const candidate = generateDemoDutchIban("NVBK");
    const exists = await prisma.bankAccount.findUnique({ where: { iban: candidate }, select: { id: true } });
    if (!exists) return candidate;
  }
  return generateDemoDutchIban("NVBK");
}

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const ip = getClientIp(request);
  const rate = await checkRateLimit(`auth:register:${ip}`, 10, 600);
  if (!rate.allowed) {
    return NextResponse.json(
      { error: "Too many registration attempts. Please try again later." },
      { status: 429, headers: { "Retry-After": String(rate.retryAfterSeconds) } }
    );
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = registerSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json(
      { error: "Validation failed", details: parsed.error.flatten().fieldErrors },
      { status: 400 }
    );
  }

  const email = parsed.data.email.toLowerCase();
  const existing = await prisma.user.findUnique({ where: { email }, select: { id: true } });
  if (existing) {
    return NextResponse.json({ error: "An account with this email already exists" }, { status: 409 });
  }

  const passwordHash = await hashPassword(parsed.data.password);
  const eurIban = await generateUniqueIban();
  const cardLast4 = crypto.randomInt(1000, 9999).toString();
  const now = new Date();
  const userAgent = request.headers.get("user-agent") ?? undefined;

  const created = await prisma.$transaction(async (tx) => {
    const user = await tx.user.create({
      data: {
        email,
        passwordHash,
        fullName: parsed.data.fullName,
        role: UserRole.CUSTOMER,
        preferredLocale: parsed.data.preferredLocale,
      },
    });

    const checkingAccount = await tx.bankAccount.create({
      data: {
        userId: user.id,
        iban: eurIban,
        currency: Currency.EUR,
        accountType: AccountType.CHECKING,
        balanceCents: 0n,
      },
    });

    await tx.virtualCard.create({
      data: {
        userId: user.id,
        accountId: checkingAccount.id,
        last4: cardLast4,
        cardholderName: user.fullName.toUpperCase(),
        expiryMonth: now.getUTCMonth() + 1,
        expiryYear: now.getUTCFullYear() + 4,
        monthlyLimitCents: 250000n, // €2,500.00 default monthly cap
      },
    });

    await writeAuditLog(
      {
        actorUserId: user.id,
        targetUserId: user.id,
        action: "USER_REGISTERED",
        severity: AuditSeverity.INFO,
        ipAddress: ip,
        userAgent,
        metadata: { email: user.email, checkingIban: eurIban },
      },
      tx
    );

    return { user, checkingAccount };
  });

  const session = await createUserSession(created.user.id, {
    twoFactorVerified: false,
    ipAddress: ip,
    userAgent,
  });

  const response = NextResponse.json(
    {
      user: {
        id: created.user.id,
        email: created.user.email,
        fullName: created.user.fullName,
        role: created.user.role,
        preferredLocale: created.user.preferredLocale,
        totpEnabled: created.user.totpEnabled,
      },
      primaryAccount: {
        id: created.checkingAccount.id,
        iban: created.checkingAccount.iban,
        currency: created.checkingAccount.currency,
        balanceCents: created.checkingAccount.balanceCents.toString(),
      },
    },
    { status: 201 }
  );

  attachSessionCookie(response, session.rawToken, session.expiresAt);
  attachCsrfCookie(response, request.cookies.get(CSRF_COOKIE_NAME)?.value);
  return response;
}
