import { AuditSeverity } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { writeAuditLog } from "@/lib/audit";
import { prisma } from "@/lib/prisma";
import { getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { clearSessionCookie, getAuthenticatedSession } from "@/lib/session";

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const session = await getAuthenticatedSession(request);
  if (session) {
    await prisma.session.deleteMany({ where: { id: session.sessionId } });
    await writeAuditLog({
      actorUserId: session.user.id,
      targetUserId: session.user.id,
      action: "LOGOUT",
      severity: AuditSeverity.INFO,
      ipAddress: getClientIp(request),
      userAgent: request.headers.get("user-agent") ?? undefined,
    });
  }

  const response = NextResponse.json({ ok: true }, { status: 200 });
  clearSessionCookie(response);
  return response;
}
