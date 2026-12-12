import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { decryptSensitiveString, verifyPassword } from "@/lib/crypto";
import { prisma } from "@/lib/prisma";
import {
  attachCsrfCookie,
  checkRateLimit,
  CSRF_COOKIE_NAME,
  getClientIp,
  verifyCsrfAndOrigin,
} from "@/lib/security";
import { attachSessionCookie, createUserSession } from "@/lib/session";
import { verifyTotpCode } from "@/lib/totp";
import { loginSchema } from "@/lib/validators/auth";

const MAX_FAILED_ATTEMPTS = 5;
const LOCKOUT_MS = 15 * 60 * 1000;

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const ip = getClientIp(request);
  const rate = await checkRateLimit(`auth:login:${ip}`, 15, 300);
  if (!rate.allowed) {
    return NextResponse.json(
      { error: "Too many login attempts. Please wait before trying again." },
      { status: 429, headers: { "Retry-After": String(rate.retryAfterSeconds) } }
    );
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = loginSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json({ error: "Invalid email or password format" }, { status: 400 });
  }

  const email = parsed.data.email.toLowerCase();
  const userAgent = request.headers.get("user-agent") ?? undefined;
  const user = await prisma.user.findUnique({ where: { email } });

  if (!user || user.gdprDeletedAt) {
    return NextResponse.json({ error: "Invalid email or password" }, { status: 401 });
  }

  if (user.isFrozen) {
    await writeAuditLog({
      actorUserId: user.id,
      targetUserId: user.id,
      action: "LOGIN_BLOCKED_FROZEN",
      severity: AuditSeverity.WARN,
      ipAddress: ip,
      userAgent,
    });
    return NextResponse.json({ error: "This account has been frozen by compliance." }, { status: 403 });
  }

  if (user.lockedUntil && user.lockedUntil > new Date()) {
    return NextResponse.json(
      {
        error: "Account temporarily locked after 5 failed login attempts.",
        lockedUntil: user.lockedUntil.toISOString(),
      },
      { status: 423 }
    );
  }

  const passwordValid = await verifyPassword(user.passwordHash, parsed.data.password);
  if (!passwordValid) {
    const nextFailed = user.failedLoginAttempts + 1;
    const shouldLock = nextFailed >= MAX_FAILED_ATTEMPTS;
    const lockedUntil = shouldLock ? new Date(Date.now() + LOCKOUT_MS) : null;

    await prisma.user.update({
      where: { id: user.id },
      data: {
        failedLoginAttempts: nextFailed,
        lockedUntil,
      },
    });

    await writeAuditLog({
      actorUserId: user.id,
      targetUserId: user.id,
      action: shouldLock ? "LOGIN_ACCOUNT_LOCKED" : "LOGIN_FAILED",
      severity: shouldLock ? AuditSeverity.CRITICAL : AuditSeverity.WARN,
      ipAddress: ip,
      userAgent,
      metadata: { failedAttempts: nextFailed, lockedUntil: lockedUntil?.toISOString() ?? null },
    });

    return NextResponse.json(
      {
        error: shouldLock
          ? "Account locked for 15 minutes after 5 failed attempts."
          : "Invalid email or password",
      },
      { status: shouldLock ? 423 : 401 }
    );
  }

  let twoFactorVerified = false;
  if (user.totpEnabled) {
    if (!parsed.data.totpCode) {
      return NextResponse.json(
        { requiresTwoFactor: true, message: "Enter your 6-digit authenticator code." },
        { status: 200 }
      );
    }
    if (!user.totpSecretEncrypted) {
      return NextResponse.json({ error: "2FA configuration invalid" }, { status: 500 });
    }
    const secret = decryptSensitiveString(user.totpSecretEncrypted);
    if (!verifyTotpCode(secret, parsed.data.totpCode)) {
      await writeAuditLog({
        actorUserId: user.id,
        targetUserId: user.id,
        action: "LOGIN_2FA_FAILED",
        severity: AuditSeverity.WARN,
        ipAddress: ip,
        userAgent,
      });
      return NextResponse.json({ error: "Invalid 2FA verification code" }, { status: 401 });
    }
    twoFactorVerified = true;
  }

  await prisma.user.update({
    where: { id: user.id },
    data: { failedLoginAttempts: 0, lockedUntil: null },
  });

  const session = await createUserSession(user.id, {
    twoFactorVerified,
    ipAddress: ip,
    userAgent,
  });

  await writeAuditLog({
    actorUserId: user.id,
    targetUserId: user.id,
    action: "LOGIN_SUCCEEDED",
    severity: AuditSeverity.INFO,
    ipAddress: ip,
    userAgent,
    metadata: { twoFactorVerified },
  });

  const response = NextResponse.json(
    {
      user: {
        id: user.id,
        email: user.email,
        fullName: user.fullName,
        role: user.role,
        preferredLocale: user.preferredLocale,
        totpEnabled: user.totpEnabled,
      },
    },
    { status: 200 }
  );

  attachSessionCookie(response, session.rawToken, session.expiresAt);
  attachCsrfCookie(response, request.cookies.get(CSRF_COOKIE_NAME)?.value);
  return response;
}
