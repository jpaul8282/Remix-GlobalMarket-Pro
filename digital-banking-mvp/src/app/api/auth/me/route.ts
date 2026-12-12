import { NextRequest, NextResponse } from "next/server";
import { attachCsrfCookie, CSRF_COOKIE_NAME } from "@/lib/security";
import { getAuthenticatedSession } from "@/lib/session";

export async function GET(request: NextRequest) {
  const session = await getAuthenticatedSession(request);
  const response = NextResponse.json(
    {
      authenticated: Boolean(session),
      user: session?.user ?? null,
      twoFactorVerified: session?.twoFactorVerified ?? false,
      lastStepUpAt: session?.lastStepUpAt?.toISOString() ?? null,
    },
    { status: 200 }
  );

  attachCsrfCookie(response, request.cookies.get(CSRF_COOKIE_NAME)?.value);
  return response;
}
