import { NextRequest, NextResponse } from "next/server";
import { attachCsrfCookie, CSRF_COOKIE_NAME } from "@/lib/security";

export async function GET(request: NextRequest) {
  const existing = request.cookies.get(CSRF_COOKIE_NAME)?.value;
  const response = NextResponse.json({ ok: true });
  const token = attachCsrfCookie(response, existing);
  return NextResponse.json(
    { csrfToken: token },
    { status: 200, headers: response.headers }
  );
}
