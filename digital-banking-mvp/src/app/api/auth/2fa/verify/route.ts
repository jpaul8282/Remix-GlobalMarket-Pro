import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { decryptSensitiveString } from "@/lib/crypto";
import { prisma } from "@/lib/prisma";
import { checkRateLimit, getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { verifyTotpCode } from "@/lib/totp";
import { verifyTotpSchema } from "@/lib/validators/auth";

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const ip = getClientIp(request);
  const rate = await checkRateLimit(`auth:2fa:${auth.session.user.id}:${ip}`, 10, 300);
  if (!rate.allowed) {
    return NextResponse.json(
      { error: "Too many verification attempts. Try again later." },
      { status: 429, headers: { "Retry-After": String(rate.retryAfterSeconds) } }
    );
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = verifyTotpSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json({ error: "Enter a valid 6-digit code" }, { status: 400 });
  }

  const user = await prisma.user.findUnique({
    where: { id: auth.session.user.id },
    select: { id: true, totpSecretEncrypted: true, totpEnabled: true },
  });

  if (!user?.totpSecretEncrypted) {
    return NextResponse.json({ error: "2FA has not been initialized yet" }, { status: 400 });
  }

  const secret = decryptSensitiveString(user.totpSecretEncrypted);
  const valid = verifyTotpCode(secret, parsed.data.code);
  if (!valid) {
    await writeAuditLog({
      actorUserId: user.id,
      targetUserId: user.id,
      action: "TOTP_VERIFICATION_FAILED",
      severity: AuditSeverity.WARN,
      ipAddress: ip,
      userAgent: request.headers.get("user-agent") ?? undefined,
    });
    return NextResponse.json({ error: "Incorrect authenticator code" }, { status: 401 });
  }

  const now = new Date();
  await prisma.$transaction(async (tx) => {
    if (!user.totpEnabled) {
      await tx.user.update({
        where: { id: user.id },
        data: { totpEnabled: true },
      });
    }

    await tx.session.update({
      where: { id: auth.session.sessionId },
      data: {
        twoFactorVerified: true,
        lastStepUpAt: now,
      },
    });

    await writeAuditLog(
      {
        actorUserId: user.id,
        targetUserId: user.id,
        action: user.totpEnabled ? "STEP_UP_2FA_VERIFIED" : "TOTP_ENABLED",
        severity: AuditSeverity.INFO,
        ipAddress: ip,
        userAgent: request.headers.get("user-agent") ?? undefined,
      },
      tx
    );
  });

  return NextResponse.json(
    {
      totpEnabled: true,
      stepUpVerifiedAt: now.toISOString(),
    },
    { status: 200 }
  );
}
