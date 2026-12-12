"use client";

import React, { useState } from "react";
import { ArrowRight, CheckCircle2, ShieldAlert } from "lucide-react";
import { useApp } from "./AppContext";
import { Alert, Button, Card, Input, Label } from "./ui/primitives";
import { apiFetch, formatCentsClient } from "@/lib/client-api";
import { parseMajorToCents } from "@/lib/money";

export interface AccountItem {
  id: string;
  iban: string;
  currency: "EUR" | "USD" | "GBP";
  accountType: string;
  balanceCents: string;
  isFrozen: boolean;
}

interface ReviewPayload {
  fromAccountId: string;
  fromIban: string;
  recipientIban: string;
  recipientName: string;
  currency: "EUR" | "USD" | "GBP";
  amountCents: string;
  reference: string;
  feeCents: string;
  requiresStepUp2FA: boolean;
  totpEnabled: boolean;
}

export function TransferWizard({
  accounts,
  onCompleted,
}: {
  accounts: AccountItem[];
  onCompleted: () => Promise<void>;
}) {
  const { locale, t } = useApp();
  const [fromAccountId, setFromAccountId] = useState(accounts[0]?.id ?? "");
  const [recipientIban, setRecipientIban] = useState("");
  const [amountInput, setAmountInput] = useState("");
  const [reference, setReference] = useState("");
  const [review, setReview] = useState<ReviewPayload | null>(null);
  const [stepUpCode, setStepUpCode] = useState("");
  const [idempotencyKey, setIdempotencyKey] = useState("");
  const [loading, setLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  const selectedSourceId = fromAccountId || accounts[0]?.id || "";

  async function handleReview(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg(null);
    setSuccessMsg(null);

    const cents = parseMajorToCents(amountInput);
    if (!cents || cents <= 0n) {
      setErrorMsg("Enter a valid positive amount (e.g. 25.50)");
      return;
    }

    setLoading(true);
    try {
      const res = await apiFetch<{ review?: ReviewPayload; error?: string }>(
        "/api/transfers/review",
        {
          method: "POST",
          body: JSON.stringify({
            fromAccountId: selectedSourceId,
            recipientIban,
            amountCents: cents.toString(),
            reference,
          }),
        }
      );

      if (!res.ok || !res.data.review) {
        setErrorMsg(res.data.error || "Unable to review transfer");
        return;
      }

      setIdempotencyKey(
        typeof crypto !== "undefined" && crypto.randomUUID
          ? `tr_${crypto.randomUUID()}`
          : `tr_${Date.now()}_${Math.random().toString(36).slice(2)}`
      );
      setReview(res.data.review);
    } finally {
      setLoading(false);
    }
  }

  async function handleConfirm() {
    if (!review) return;
    setErrorMsg(null);
    setLoading(true);

    try {
      const res = await apiFetch<{ error?: string }>("/api/transfers", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: JSON.stringify({
          fromAccountId: review.fromAccountId,
          recipientIban: review.recipientIban,
          amountCents: review.amountCents,
          reference: review.reference,
          idempotencyKey,
          stepUpTotpCode: review.requiresStepUp2FA ? stepUpCode : undefined,
        }),
      });

      if (!res.ok) {
        setErrorMsg(res.data.error || "Transfer failed");
        return;
      }

      setSuccessMsg(t.transferSuccess);
      setReview(null);
      setRecipientIban("");
      setAmountInput("");
      setReference("");
      setStepUpCode("");
      await onCompleted();
    } finally {
      setLoading(false);
    }
  }

  return (
    <Card className="p-6 space-y-5 max-w-xl">
      <h2 className="text-lg font-bold text-[var(--text)]">
        {review ? t.mandatoryReviewTitle : t.transfer}
      </h2>

      {errorMsg && <Alert tone="danger">{errorMsg}</Alert>}
      {successMsg && (
        <Alert tone="success">
          <div className="flex items-center gap-2">
            <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
            <span>{successMsg}</span>
          </div>
        </Alert>
      )}

      {!review ? (
        <form onSubmit={(e) => void handleReview(e)} className="space-y-4">
          <div>
            <Label htmlFor="transfer-from">{t.fromAccount}</Label>
            <select
              id="transfer-from"
              value={selectedSourceId}
              onChange={(e) => setFromAccountId(e.target.value)}
              data-testid="transfer-from-account"
              className="w-full h-11 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 text-sm text-[var(--text)]"
            >
              {accounts.map((acc) => (
                <option key={acc.id} value={acc.id}>
                  {acc.currency} ({acc.iban}) — {formatCentsClient(acc.balanceCents, acc.currency, locale)}
                </option>
              ))}
            </select>
          </div>

          <div>
            <Label htmlFor="transfer-iban">{t.recipientIban}</Label>
            <Input
              id="transfer-iban"
              required
              value={recipientIban}
              onChange={(e) => setRecipientIban(e.target.value.toUpperCase())}
              placeholder="NL48NVBK1234567890"
              data-testid="transfer-recipient-iban"
            />
          </div>

          <div>
            <Label htmlFor="transfer-amount">{t.amountLabel}</Label>
            <Input
              id="transfer-amount"
              required
              inputMode="decimal"
              value={amountInput}
              onChange={(e) => setAmountInput(e.target.value)}
              placeholder="50.00"
              data-testid="transfer-amount"
            />
          </div>

          <div>
            <Label htmlFor="transfer-ref">{t.reference}</Label>
            <Input
              id="transfer-ref"
              value={reference}
              onChange={(e) => setReference(e.target.value)}
              maxLength={140}
              placeholder="Invoice #2026-04"
              data-testid="transfer-reference"
            />
          </div>

          <Button type="submit" size="lg" className="w-full" disabled={loading || accounts.length === 0} data-testid="transfer-review-btn">
            <span>{t.reviewTransfer}</span>
            <ArrowRight className="h-4 w-4" aria-hidden="true" />
          </Button>
        </form>
      ) : (
        <div className="space-y-4" data-testid="transfer-review-screen">
          <div className="rounded-xl border border-[var(--border)] bg-[var(--surface-muted)] p-4 space-y-2.5 text-sm">
            <div className="flex justify-between">
              <span className="text-[var(--text-muted)]">{t.fromAccount}</span>
              <span className="font-mono font-semibold">{review.fromIban}</span>
            </div>
            <div className="flex justify-between">
              <span className="text-[var(--text-muted)]">{t.recipientVerified}</span>
              <span className="font-semibold">{review.recipientName}</span>
            </div>
            <div className="flex justify-between">
              <span className="text-[var(--text-muted)]">{t.recipientIban}</span>
              <span className="font-mono font-semibold">{review.recipientIban}</span>
            </div>
            <div className="flex justify-between">
              <span className="text-[var(--text-muted)]">{t.feeLabel}</span>
              <span>{formatCentsClient(review.feeCents, review.currency, locale)}</span>
            </div>
            <div className="flex justify-between border-t border-[var(--border)] pt-2 text-base font-bold">
              <span>{t.amountLabel}</span>
              <span data-testid="review-amount-display">
                {formatCentsClient(review.amountCents, review.currency, locale)}
              </span>
            </div>
            {review.reference && (
              <div className="flex justify-between text-xs text-[var(--text-muted)]">
                <span>{t.reference}</span>
                <span>{review.reference}</span>
              </div>
            )}
          </div>

          {review.requiresStepUp2FA && (
            <div className="rounded-xl border border-amber-500/40 bg-amber-500/10 p-4 space-y-2">
              <div className="flex items-center gap-2 text-sm font-bold text-[var(--warn)]">
                <ShieldAlert className="h-4 w-4" aria-hidden="true" />
                <span>{t.stepUpRequired}</span>
              </div>
              <p className="text-xs text-[var(--text-muted)]">{t.stepUpPrompt}</p>
              <Input
                type="text"
                inputMode="numeric"
                maxLength={6}
                value={stepUpCode}
                onChange={(e) => setStepUpCode(e.target.value.replace(/\D/g, ""))}
                placeholder="123456"
                data-testid="transfer-stepup-code"
              />
            </div>
          )}

          <div className="flex gap-3">
            <Button
              type="button"
              variant="outline"
              className="flex-1"
              onClick={() => setReview(null)}
              disabled={loading}
            >
              {t.backToEdit}
            </Button>
            <Button
              type="button"
              className="flex-1"
              onClick={() => void handleConfirm()}
              disabled={loading || (review.requiresStepUp2FA && stepUpCode.length !== 6)}
              data-testid="transfer-confirm-btn"
            >
              {loading ? t.loading : t.confirmAndSend}
            </Button>
          </div>
        </div>
      )}
    </Card>
  );
}
