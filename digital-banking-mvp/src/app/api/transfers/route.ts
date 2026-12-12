import { NextRequest, NextResponse } from "next/server";
import { executeInternalTransfer, LedgerDomainError } from "@/lib/ledger";
import { checkRateLimit, getClientIp, verifyCsrfAndOrigin } from "@/lib/security";
import { requireAuthenticatedUser } from "@/lib/session";
import { transferExecuteSchema } from "@/lib/validators/banking";

export async function POST(request: NextRequest) {
  const csrfError = verifyCsrfAndOrigin(request);
  if (csrfError) return csrfError;

  const auth = await requireAuthenticatedUser(request);
  if ("errorResponse" in auth) return auth.errorResponse;

  const ip = getClientIp(request);
  const rate = await checkRateLimit(`transfer:${auth.session.user.id}:${ip}`, 20, 60);
  if (!rate.allowed) {
    return NextResponse.json(
      { error: "Transfer rate limit reached. Please wait a moment." },
      { status: 429, headers: { "Retry-After": String(rate.retryAfterSeconds) } }
    );
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const headerIdempotency = request.headers.get("idempotency-key")?.trim();
  const rawPayload =
    typeof body === "object" && body !== null
      ? { ...(body as Record<string, unknown>), idempotencyKey: (body as Record<string, unknown>).idempotencyKey ?? headerIdempotency }
      : body;

  const parsed = transferExecuteSchema.safeParse(rawPayload);
  if (!parsed.success) {
    return NextResponse.json(
      { error: "Validation failed", details: parsed.error.flatten().fieldErrors },
      { status: 400 }
    );
  }

  try {
    const result = await executeInternalTransfer({
      actorUserId: auth.session.user.id,
      sessionId: auth.session.sessionId,
      lastStepUpAt: auth.session.lastStepUpAt,
      fromAccountId: parsed.data.fromAccountId,
      recipientIban: parsed.data.recipientIban,
      amountCents: parsed.data.amountCents,
      reference: parsed.data.reference,
      idempotencyKey: parsed.data.idempotencyKey,
      stepUpTotpCode: parsed.data.stepUpTotpCode,
      ipAddress: ip,
      userAgent: request.headers.get("user-agent") ?? undefined,
    });

    return NextResponse.json(
      {
        idempotentReplay: result.idempotentReplay,
        transaction: {
          id: result.transaction.id,
          idempotencyKey: result.transaction.idempotencyKey,
          type: result.transaction.type,
          status: result.transaction.status,
          currency: result.transaction.currency,
          amountCents: result.transaction.amountCents.toString(),
          reference: result.transaction.reference,
          flaggedForReview: result.transaction.flaggedForReview,
          flagReason: result.transaction.flagReason,
          createdAt: result.transaction.createdAt.toISOString(),
          entries: result.transaction.entries.map((entry) => ({
            id: entry.id,
            accountId: entry.accountId,
            direction: entry.direction,
            amountCents: entry.amountCents.toString(),
            balanceAfterCents: entry.balanceAfterCents.toString(),
          })),
        },
      },
      { status: result.idempotentReplay ? 200 : 201 }
    );
  } catch (err) {
    if (err instanceof LedgerDomainError) {
      return NextResponse.json({ error: err.message, code: err.code }, { status: err.statusCode });
    }
    return NextResponse.json({ error: "Transfer execution failed" }, { status: 500 });
  }
}
