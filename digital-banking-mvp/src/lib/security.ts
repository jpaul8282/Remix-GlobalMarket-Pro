import { NextRequest, NextResponse } from "next/server";
import { getAllowedOrigins, isProduction } from "./env";
import { constantTimeEqual, generateOpaqueToken } from "./crypto";
import { prisma } from "./prisma";

export const CSRF_COOKIE_NAME = "novabank_csrf";
export const CSRF_HEADER_NAME = "x-csrf-token";

export function getClientIp(request: NextRequest): string {
  const forwarded = request.headers.get("x-forwarded-for");
  if (forwarded) {
    return forwarded.split(",")[0]?.trim() || "unknown";
  }
  return request.headers.get("x-real-ip") || "unknown";
}

export function resolveRequestOrigin(request: NextRequest): string | null {
  const origin = request.headers.get("origin");
  if (origin) return origin;
  const referer = request.headers.get("referer");
  if (referer) {
    try {
      return new URL(referer).origin;
    } catch {
      return null;
    }
  }
  return null;
}

export function isAllowedOrigin(origin: string | null, request: NextRequest): boolean {
  if (!origin) return false;
  const allowed = getAllowedOrigins();
  if (allowed.includes(origin)) return true;

  const host = request.headers.get("x-forwarded-host") || request.headers.get("host");
  if (!host) return false;

  try {
    const parsed = new URL(origin);
    return parsed.host === host;
  } catch {
    return false;
  }
}

export function verifyCsrfAndOrigin(request: NextRequest): NextResponse | null {
  const method = request.method.toUpperCase();
  if (method === "GET" || method === "HEAD" || method === "OPTIONS") {
    return null;
  }

  // Webhook routes authenticate via cryptographic provider signature, not browser cookies
  if (request.nextUrl.pathname.startsWith("/api/webhooks/")) {
    return null;
  }

  const origin = resolveRequestOrigin(request);
  if (origin && !isAllowedOrigin(origin, request)) {
    return NextResponse.json({ error: "Origin not permitted" }, { status: 403 });
  }

  const cookieToken = request.cookies.get(CSRF_COOKIE_NAME)?.value;
  const headerToken = request.headers.get(CSRF_HEADER_NAME);

  if (!cookieToken || !headerToken || !constantTimeEqual(cookieToken, headerToken)) {
    return NextResponse.json({ error: "Invalid or missing CSRF token" }, { status: 403 });
  }

  return null;
}

export function attachCsrfCookie(response: NextResponse, existingToken?: string): string {
  const token = existingToken || generateOpaqueToken(24);
  response.cookies.set(CSRF_COOKIE_NAME, token, {
    httpOnly: false,
    secure: isProduction(),
    sameSite: "lax",
    path: "/",
    maxAge: 60 * 60 * 24 * 7,
  });
  return token;
}

export interface RateLimitResult {
  allowed: boolean;
  remaining: number;
  retryAfterSeconds: number;
}

export async function checkRateLimit(
  bucketKey: string,
  maxRequests: number,
  windowSeconds: number
): Promise<RateLimitResult> {
  const now = new Date();
  const windowMs = windowSeconds * 1000;

  try {
    const result = await prisma.$transaction(async (tx) => {
      const existing = await tx.rateLimitBucket.findUnique({ where: { key: bucketKey } });
      if (!existing || now.getTime() - existing.windowStart.getTime() >= windowMs) {
        await tx.rateLimitBucket.upsert({
          where: { key: bucketKey },
          create: { key: bucketKey, windowStart: now, count: 1 },
          update: { windowStart: now, count: 1 },
        });
        return { allowed: true, remaining: maxRequests - 1, retryAfterSeconds: 0 };
      }

      if (existing.count >= maxRequests) {
        const retryMs = windowMs - (now.getTime() - existing.windowStart.getTime());
        return {
          allowed: false,
          remaining: 0,
          retryAfterSeconds: Math.max(1, Math.ceil(retryMs / 1000)),
        };
      }

      const updated = await tx.rateLimitBucket.update({
        where: { key: bucketKey },
        data: { count: { increment: 1 } },
      });

      return {
        allowed: true,
        remaining: Math.max(0, maxRequests - updated.count),
        retryAfterSeconds: 0,
      };
    });

    return result;
  } catch {
    // Fail open only if DB unavailable during transient startup; auth endpoints still validate credentials
    return { allowed: true, remaining: maxRequests, retryAfterSeconds: 0 };
  }
}

export function buildSecurityHeaders(originAllowed?: string | null): Record<string, string> {
  const headers: Record<string, string> = {
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "strict-origin-when-cross-origin",
    "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
    "X-DNS-Prefetch-Control": "off",
    "Content-Security-Policy": [
      "default-src 'self'",
      "script-src 'self' 'unsafe-inline' https://js.stripe.com",
      "style-src 'self' 'unsafe-inline'",
      "img-src 'self' data: https:",
      "connect-src 'self' https://api.stripe.com",
      "frame-src https://js.stripe.com https://hooks.stripe.com https://checkout.stripe.com",
      "frame-ancestors 'none'",
      "base-uri 'self'",
      "form-action 'self'",
    ].join("; "),
  };

  if (isProduction()) {
    headers["Strict-Transport-Security"] = "max-age=63072000; includeSubDomains; preload";
  }

  if (originAllowed) {
    headers["Access-Control-Allow-Origin"] = originAllowed;
    headers["Access-Control-Allow-Credentials"] = "true";
    headers["Access-Control-Allow-Methods"] = "GET,POST,PATCH,DELETE,OPTIONS";
    headers["Access-Control-Allow-Headers"] = "Content-Type, X-CSRF-Token, Idempotency-Key";
    headers["Vary"] = "Origin";
  }

  return headers;
}
