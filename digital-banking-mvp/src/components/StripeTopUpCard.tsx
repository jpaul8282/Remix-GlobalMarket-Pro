"use client";

import React, { useState } from "react";
import { CreditCard } from "lucide-react";
import { useApp } from "./AppContext";
import { AccountItem } from "./TransferWizard";
import { Alert, Button, Card, Input, Label } from "./ui/primitives";
import { apiFetch, formatCentsClient } from "@/lib/client-api";
import { parseMajorToCents } from "@/lib/money";

export function StripeTopUpCard({ accounts }: { accounts: AccountItem[] }) {
  const { locale, t } = useApp();
  const [accountId, setAccountId] = useState(accounts[0]?.id ?? "");
  const [paymentMethod, setPaymentMethod] = useState<"card" | "ideal" | "sepa_debit">("ideal");
  const [amountInput, setAmountInput] = useState("100.00");
  const [loading, setLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const selectedAccount = accounts.find((a) => a.id === (accountId || accounts[0]?.id)) ?? accounts[0];
  const isEur = selectedAccount?.currency === "EUR";

  async function handleCheckout(e: React.FormEvent) {
    e.preventDefault();
    if (!selectedAccount) return;
    setErrorMsg(null);

    const cents = parseMajorToCents(amountInput);
    if (!cents || cents < 100n) {
      setErrorMsg("Minimum top-up is 1.00");
      return;
    }

    const chosenMethod = isEur ? paymentMethod : "card";
    const idempotencyKey =
      typeof crypto !== "undefined" && crypto.randomUUID
        ? `topup_${crypto.randomUUID()}`
        : `topup_${Date.now()}`;

    setLoading(true);
    try {
      const res = await apiFetch<{ checkoutUrl?: string; error?: string }>(
        "/api/topups/checkout",
        {
          method: "POST",
          headers: { "Idempotency-Key": idempotencyKey },
          body: JSON.stringify({
            accountId: selectedAccount.id,
            amountCents: cents.toString(),
            paymentMethod: chosenMethod,
            idempotencyKey,
          }),
        }
      );

      if (!res.ok || !res.data.checkoutUrl) {
        setErrorMsg(res.data.error || "Unable to create Stripe test checkout");
        return;
      }

      window.location.assign(res.data.checkoutUrl);
    } finally {
      setLoading(false);
    }
  }

  return (
    <Card className="p-6 space-y-4 max-w-xl">
      <div className="flex items-center gap-2">
        <CreditCard className="h-5 w-5 text-[var(--primary)]" aria-hidden="true" />
        <h2 className="text-lg font-bold text-[var(--text)]">{t.topUp}</h2>
      </div>
      <p className="text-xs text-[var(--text-muted)]">{t.topUpWebhookNote}</p>

      {errorMsg && <Alert tone="danger">{errorMsg}</Alert>}

      <form onSubmit={(e) => void handleCheckout(e)} className="space-y-4">
        <div>
          <Label htmlFor="topup-account">{t.accounts}</Label>
          <select
            id="topup-account"
            value={selectedAccount?.id ?? ""}
            onChange={(e) => setAccountId(e.target.value)}
            data-testid="topup-account"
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
          <Label>{t.paymentMethod}</Label>
          <div className="grid grid-cols-3 gap-2">
            {(["ideal", "card", "sepa_debit"] as const).map((method) => {
              const disabled = !isEur && method !== "card";
              const active = (isEur ? paymentMethod : "card") === method;
              return (
                <button
                  key={method}
                  type="button"
                  disabled={disabled}
                  onClick={() => setPaymentMethod(method)}
                  data-testid={`topup-method-${method}`}
                  className={`h-10 rounded-xl border text-xs font-semibold transition cursor-pointer disabled:opacity-40 ${
                    active
                      ? "border-[var(--primary)] bg-blue-500/10 text-[var(--primary)]"
                      : "border-[var(--border)] text-[var(--text)]"
                  }`}
                >
                  {method === "ideal" ? "iDEAL (EUR)" : method === "sepa_debit" ? "SEPA Debit" : "Card"}
                </button>
              );
            })}
          </div>
        </div>

        <div>
          <Label htmlFor="topup-amount">{t.amountLabel}</Label>
          <div className="flex gap-2 mb-2">
            {["25.00", "100.00", "250.00"].map((preset) => (
              <Button
                key={preset}
                type="button"
                variant="outline"
                size="sm"
                onClick={() => setAmountInput(preset)}
              >
                {preset}
              </Button>
            ))}
          </div>
          <Input
            id="topup-amount"
            required
            inputMode="decimal"
            value={amountInput}
            onChange={(e) => setAmountInput(e.target.value)}
            data-testid="topup-amount"
          />
        </div>

        <Button
          type="submit"
          size="lg"
          className="w-full"
          disabled={loading || !selectedAccount}
          data-testid="topup-submit-btn"
        >
          {loading ? t.loading : t.startStripeTopUp}
        </Button>
      </form>
    </Card>
  );
}
