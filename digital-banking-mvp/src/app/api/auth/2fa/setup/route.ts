import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { encryptSensitiveString } from "@/lib/crypto";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { buildOtpAuthUri, buildTotpQrDataUrl, generateBase32Secret } from "@/lib/totp";

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const user = await prisma.user.findUnique({
    where: { id: auth.session.user.id },
    select: { id: true, email: true, totpEnabled: true },
  });

  if (!user) {
    return NextResponse.json({ error: "User not found" }, { status: 404 });
  }

  if (user.totpEnabled) {
    return NextResponse.json({ error: "2FA is already enabled on this account" }, { status: 409 });
  }

  const secretBase32 = generateBase32Secret(20);
  const encryptedSecret = encryptSensitiveString(secretBase32);
  const otpAuthUri = buildOtpAuthUri(user.email, secretBase32);
  const qrDataUrl = await buildTotpQrDataUrl(otpAuthUri);

  await prisma.user.update({
    where: { id: user.id },
    data: { totpSecretEncrypted: encryptedSecret },
  });

  await writeAuditLog({
    actorUserId: user.id,
    targetUserId: user.id,
    action: "TOTP_SETUP_INITIATED",
    severity: AuditSeverity.INFO,
    ipAddress: getClientIp(request),
    userAgent: request.headers.get("user-agent") ?? undefined,
  });

  return NextResponse.json(
    {
      secret: secretBase32,
      otpAuthUri,
      qrDataUrl,
    },
    { status: 200 }
  );
}
