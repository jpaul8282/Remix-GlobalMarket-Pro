import { NextRequest, NextResponse } from "next/server";
import { prisma } from "@/lib/prisma";
import { verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { preferencesPatchSchema } from "@/lib/validators/banking";

export async function PATCH(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const parsed = preferencesPatchSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json({ error: "Invalid locale preference" }, { status: 400 });
  }

  const updated = await prisma.user.update({
    where: { id: auth.session.user.id },
    data: { preferredLocale: parsed.data.preferredLocale },
    select: { preferredLocale: true },
  });

  return NextResponse.json({ preferredLocale: updated.preferredLocale });
}
