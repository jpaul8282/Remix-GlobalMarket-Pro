import { NextRequest, NextResponse } from "next/server";
import { buildSecurityHeaders, isAllowedOrigin } from "./lib/security";

export function middleware(request: NextRequest) {
  const origin = request.headers.get("origin");
  const allowedOrigin = origin && isAllowedOrigin(origin, request) ? origin : null;

  if (request.method === "OPTIONS" && request.nextUrl.pathname.startsWith("/api/")) {
    if (origin && !allowedOrigin) {
      return NextResponse.json({ error: "CORS origin denied" }, { status: 403 });
    }
    const preflight = new NextResponse(null, { status: 204 });
    const headers = buildSecurityHeaders(allowedOrigin);
    Object.entries(headers).forEach(([k, v]) => preflight.headers.set(k, v));
    return preflight;
  }

  const response = NextResponse.next();
  const headers = buildSecurityHeaders(allowedOrigin);
  Object.entries(headers).forEach(([k, v]) => response.headers.set(k, v));
  return response;
}

export const config = {
  matcher: ["/((?!_next/static|_next/image|favicon.ico).*)"],
};
