import { UserRole } from "@prisma/client";
import { NextRequest, NextResponse } from "next/server";
import { generateOpaqueToken, hashSessionToken } from "./crypto";
import { isProduction } from "./env";
import { prisma } from "./prisma";

export const SESSION_COOKIE_NAME = "novabank_session";
export const SESSION_TTL_MS = 1000 * 60 * 60 * 24 * 7; // 7 days
export const STEP_UP_TTL_MS = 1000 * 60 * 5; // 5 minutes for > €500 transfers

export interface AuthenticatedSession {
  sessionId: string;
  twoFactorVerified: boolean;
  lastStepUpAt: Date | null;
  user: {
    id: string;
    email: string;
    fullName: string;
    role: UserRole;
    preferredLocale: "NL" | "EN";
    totpEnabled: boolean;
    isFrozen: boolean;
  };
}

export async function createUserSession(
  userId: string,
  options: { twoFactorVerified: boolean; ipAddress?: string; userAgent?: string }
): Promise<{ rawToken: string; expiresAt: Date }> {
  const rawToken = generateOpaqueToken(32);
  const tokenHash = hashSessionToken(rawToken);
  const expiresAt = new Date(Date.now() + SESSION_TTL_MS);

  await prisma.session.create({
    data: {
      tokenHash,
      userId,
      twoFactorVerified: options.twoFactorVerified,
      lastStepUpAt: options.twoFactorVerified ? new Date() : null,
      ipAddress: options.ipAddress ?? null,
      userAgent: options.userAgent?.slice(0, 255) ?? null,
      expiresAt,
    },
  });

  return { rawToken, expiresAt };
}

export function attachSessionCookie(response: NextResponse, rawToken: string, expiresAt: Date): void {
  response.cookies.set(SESSION_COOKIE_NAME, rawToken, {
    httpOnly: true,
    secure: isProduction(),
    sameSite: "lax",
    path: "/",
    expires: expiresAt,
  });
}

export function clearSessionCookie(response: NextResponse): void {
  response.cookies.set(SESSION_COOKIE_NAME, "", {
    httpOnly: true,
    secure: isProduction(),
    sameSite: "lax",
    path: "/",
    maxAge: 0,
  });
}

export async function getAuthenticatedSession(request: NextRequest): Promise<AuthenticatedSession | null> {
  const rawToken = request.cookies.get(SESSION_COOKIE_NAME)?.value;
  if (!rawToken) return null;

  const tokenHash = hashSessionToken(rawToken);
  const session = await prisma.session.findUnique({
    where: { tokenHash },
    include: {
      user: {
        select: {
          id: true,
          email: true,
          fullName: true,
          role: true,
          preferredLocale: true,
          totpEnabled: true,
          isFrozen: true,
          gdprDeletedAt: true,
        },
      },
    },
  });

  if (!session || session.expiresAt < new Date() || session.user.gdprDeletedAt) {
    return null;
  }

  return {
    sessionId: session.id,
    twoFactorVerified: session.twoFactorVerified,
    lastStepUpAt: session.lastStepUpAt,
    user: {
      id: session.user.id,
      email: session.user.email,
      fullName: session.user.fullName,
      role: session.user.role,
      preferredLocale: session.user.preferredLocale,
      totpEnabled: session.user.totpEnabled,
      isFrozen: session.user.isFrozen,
    },
  };
}

export async function requireAuthenticatedUser(
  request: NextRequest
): Promise<{ session: AuthenticatedSession } | { errorResponse: NextResponse }> {
  const session = await getAuthenticatedSession(request);
  if (!session) {
    return {
      errorResponse: NextResponse.json({ error: "Authentication required" }, { status: 401 }),
    };
  }
  if (session.user.isFrozen) {
    return {
      errorResponse: NextResponse.json(
        { error: "Account is frozen. Contact compliance support." },
        { status: 403 }
      ),
    };
  }
  return { session };
}

export async function requireAdminUser(
  request: NextRequest
): Promise<{ session: AuthenticatedSession } | { errorResponse: NextResponse }> {
  const result = await requireAuthenticatedUser(request);
  if ("errorResponse" in result) return result;
  if (result.session.user.role !== UserRole.ADMIN) {
    return {
      errorResponse: NextResponse.json({ error: "Administrator access required" }, { status: 403 }),
    };
  }
  return result;
}
