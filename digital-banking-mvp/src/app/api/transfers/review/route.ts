import { NextRequest, NextResponse } from "next/server";
import { STEP_UP_THRESHOLD_CENTS } from "@/lib/ledger";
import { prisma } from "@/lib/prisma";
import { verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser, STEP_UP_TTL_MS } from "@/lib/session";
import { transferReviewSchema } from "@/lib/validators/banking";

export async function POST(request: NextRequest) {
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

  const parsed = transferReviewSchema.safeParse(body);
  if (!parsed.success) {
    return NextResponse.json(
      { error: "Validation failed", details: parsed.error.flatten().fieldErrors },
      { status: 400 }
    );
  }

  const source = await prisma.bankAccount.findFirst({
    where: {
      id: parsed.data.fromAccountId,
      userId: auth.session.user.id,
      isSystem: false,
    },
  });

  if (!source) {
    return NextResponse.json({ error: "Source account not found" }, { status: 404 });
  }
  if (source.isFrozen) {
    return NextResponse.json({ error: "Source account is frozen" }, { status: 403 });
  }

  const recipient = await prisma.bankAccount.findUnique({
    where: { iban: parsed.data.recipientIban },
    include: { user: { select: { fullName: true, isFrozen: true } } },
  });

  if (!recipient || recipient.isSystem || !recipient.user) {
    return NextResponse.json({ error: "Recipient IBAN does not belong to an active customer" }, { status: 404 });
  }
  if (recipient.id === source.id) {
    return NextResponse.json({ error: "Source and destination IBAN must differ" }, { status: 400 });
  }
  if (recipient.currency !== source.currency) {
    return NextResponse.json(
      { error: `Recipient account is in ${recipient.currency}, expected ${source.currency}` },
      { status: 400 }
    );
  }
  if (recipient.isFrozen || recipient.user.isFrozen) {
    return NextResponse.json({ error: "Recipient account cannot receive transfers right now" }, { status: 403 });
  }
  if (source.balanceCents < parsed.data.amountCents) {
    return NextResponse.json({ error: "Insufficient balance for this transfer" }, { status: 422 });
  }

  const needsStepUp = parsed.data.amountCents > STEP_UP_THRESHOLD_CENTS;
  const stepUpFresh =
    auth.session.lastStepUpAt && Date.now() - auth.session.lastStepUpAt.getTime() <= STEP_UP_TTL_MS;

  return NextResponse.json({
    review: {
      fromAccountId: source.id,
      fromIban: source.iban,
      recipientIban: recipient.iban,
      recipientName: recipient.user.fullName,
      currency: source.currency,
      amountCents: parsed.data.amountCents.toString(),
      reference: parsed.data.reference,
      feeCents: "0",
      requiresStepUp2FA: needsStepUp && !stepUpFresh,
      totpEnabled: auth.session.user.totpEnabled,
    },
  });
}
