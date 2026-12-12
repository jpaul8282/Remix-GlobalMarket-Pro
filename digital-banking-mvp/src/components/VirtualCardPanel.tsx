"use client";

import React, { useState } from "react";
import { Snowflake, Unlock } from "lucide-react";
import { useApp } from "./AppContext";
import { Alert, Badge, Button, Card, Input, Label } from "./ui/primitives";
import { apiFetch, formatCentsClient } from "@/lib/client-api";
import { parseMajorToCents } from "@/lib/money";

export interface VirtualCardItem {
  id: string;
  accountId: string;
  accountIban: string;
  currency: "EUR" | "USD" | "GBP";
  last4: string;
  cardholderName: string;
  expiryMonth: number;
  expiryYear: number;
  isFrozen: boolean;
  monthlyLimitCents: string;
  spentThisMonthCents: string;
}

export function VirtualCardPanel({
  cards,
  onUpdated,
}: {
  cards: VirtualCardItem[];
  onUpdated: () => Promise<void>;
}) {
  const { locale, t } = useApp();
  const card = cards[0];
  const [limitInput, setLimitInput] = useState(
    card ? (Number(BigInt(card.monthlyLimitCents)) / 100).toFixed(2) : "2500.00"
  );
  const [saving, setSaving] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  if (!card) {
    return (
      <Card className="p-6 text-sm text-[var(--text-muted)]">
        No virtual card provisioned yet.
      </Card>
    );
  }

  const activeCard = card;
  const limitBig = BigInt(activeCard.monthlyLimitCents);
  const spentBig = BigInt(activeCard.spentThisMonthCents);
  const pct = limitBig > 0n ? Math.min(100, Number((spentBig * 100n) / limitBig)) : 0;

  async function toggleFreeze() {
    setErrorMsg(null);
    setSaving(true);
    try {
      const res = await apiFetch<{ error?: string }>("/api/cards", {
        method: "PATCH",
        body: JSON.stringify({ cardId: activeCard.id, isFrozen: !activeCard.isFrozen }),
      });
      if (!res.ok) {
        setErrorMsg(res.data.error || "Failed to update card status");
        return;
      }
      await onUpdated();
    } finally {
      setSaving(false);
    }
  }

  async function saveMonthlyLimit(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg(null);
    const cents = parseMajorToCents(limitInput);
    if (cents === null) {
      setErrorMsg("Enter a valid limit (e.g. 2500.00)");
      return;
    }
    setSaving(true);
    try {
      const res = await apiFetch<{ error?: string }>("/api/cards", {
        method: "PATCH",
        body: JSON.stringify({ cardId: activeCard.id, monthlyLimitCents: cents.toString() }),
      });
      if (!res.ok) {
        setErrorMsg(res.data.error || "Failed to update spending limit");
        return;
      }
      await onUpdated();
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="grid grid-cols-1 lg:grid-cols-2 gap-6 max-w-4xl">
      <div
        className={`relative overflow-hidden rounded-3xl p-6 text-white shadow-lg transition ${
          activeCard.isFrozen
            ? "bg-gradient-to-br from-slate-700 via-slate-800 to-slate-900"
            : "bg-gradient-to-br from-[#0f52ba] via-[#1d4ed8] to-[#0284c7]"
        }`}
      >
        <div className="flex items-center justify-between">
          <span className="text-xs font-bold tracking-widest uppercase opacity-80">
            NovaBank Virtual Debit
          </span>
          <Badge tone={activeCard.isFrozen ? "warn" : "success"}>
            {activeCard.isFrozen ? t.cardFrozenBadge : t.cardActiveBadge}
          </Badge>
        </div>

        <div className="mt-8 font-mono text-xl sm:text-2xl tracking-widest">
          •••• •••• •••• {activeCard.last4}
        </div>

        <div className="mt-8 flex items-end justify-between">
          <div>
            <div className="text-[10px] uppercase opacity-75">Cardholder</div>
            <div className="text-sm font-semibold">{activeCard.cardholderName}</div>
          </div>
          <div className="text-right">
            <div className="text-[10px] uppercase opacity-75">Expires</div>
            <div className="font-mono text-sm font-semibold">
              {String(activeCard.expiryMonth).padStart(2, "0")}/
              {activeCard.expiryYear.toString().slice(-2)}
            </div>
          </div>
        </div>
      </div>

      <Card className="p-6 space-y-5">
        {errorMsg && <Alert tone="danger">{errorMsg}</Alert>}

        <div className="space-y-2">
          <div className="flex justify-between text-xs font-semibold">
            <span className="text-[var(--text-muted)]">{t.spentThisMonth}</span>
            <span>
              {formatCentsClient(activeCard.spentThisMonthCents, activeCard.currency, locale)} /{" "}
              {formatCentsClient(activeCard.monthlyLimitCents, activeCard.currency, locale)}
            </span>
          </div>
          <div className="h-2.5 w-full rounded-full bg-[var(--surface-muted)] overflow-hidden">
            <div
              className="h-full rounded-full bg-[var(--primary)] transition-all"
              style={{ width: `${pct}%` }}
            />
          </div>
        </div>

        <Button
          type="button"
          variant={activeCard.isFrozen ? "primary" : "outline"}
          className="w-full"
          disabled={saving}
          onClick={() => void toggleFreeze()}
          data-testid="card-freeze-toggle"
        >
          {activeCard.isFrozen ? (
            <>
              <Unlock className="h-4 w-4" aria-hidden="true" />
              <span>{t.unfreezeCard}</span>
            </>
          ) : (
            <>
              <Snowflake className="h-4 w-4" aria-hidden="true" />
              <span>{t.freezeCard}</span>
            </>
          )}
        </Button>

        <form
          onSubmit={(e) => void saveMonthlyLimit(e)}
          className="space-y-3 pt-2 border-t border-[var(--border)]"
        >
          <div>
            <Label htmlFor="card-limit">
              {t.monthlyLimit} ({activeCard.currency})
            </Label>
            <Input
              id="card-limit"
              inputMode="decimal"
              value={limitInput}
              onChange={(e) => setLimitInput(e.target.value)}
              data-testid="card-limit-input"
            />
          </div>
          <Button
            type="submit"
            variant="secondary"
            className="w-full"
            disabled={saving}
            data-testid="card-limit-save"
          >
            {t.saveLimit}
          </Button>
        </form>
      </Card>
    </div>
  );
}
