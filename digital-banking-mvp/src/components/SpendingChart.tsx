"use client";

import React from "react";
import { Card } from "./ui/primitives";
import { useApp } from "./AppContext";
import { formatCentsClient } from "@/lib/client-api";

export interface TxSummaryItem {
  entryId: string;
  direction: "DEBIT" | "CREDIT";
  currency: "EUR" | "USD" | "GBP";
  amountCents: string;
  createdAt: string;
}

export function SpendingChart({ items }: { items: TxSummaryItem[] }) {
  const { locale, t } = useApp();

  const eurItems = items.filter((i) => i.currency === "EUR");
  const buckets = new Map<string, { inflow: bigint; outflow: bigint }>();

  for (const item of eurItems) {
    const monthKey = item.createdAt.slice(0, 7);
    const current = buckets.get(monthKey) ?? { inflow: 0n, outflow: 0n };
    const amt = BigInt(item.amountCents);
    if (item.direction === "CREDIT") {
      current.inflow += amt;
    } else {
      current.outflow += amt;
    }
    buckets.set(monthKey, current);
  }

  const months = Array.from(buckets.entries())
    .sort(([a], [b]) => a.localeCompare(b))
    .slice(-4);

  const maxCents = months.reduce((acc, [, v]) => {
    const m = v.inflow > v.outflow ? v.inflow : v.outflow;
    return m > acc ? m : acc;
  }, 100n);

  return (
    <Card className="p-5 space-y-4">
      <div className="flex items-center justify-between gap-2">
        <h2 className="text-sm font-bold text-[var(--text)]">{t.spendingChartTitle}</h2>
        <div className="flex items-center gap-3 text-xs text-[var(--text-muted)]">
          <span className="inline-flex items-center gap-1.5">
            <span className="h-2.5 w-2.5 rounded-full bg-emerald-500" />
            {t.inflow}
          </span>
          <span className="inline-flex items-center gap-1.5">
            <span className="h-2.5 w-2.5 rounded-full bg-[var(--primary)]" />
            {t.outflow}
          </span>
        </div>
      </div>

      {months.length === 0 ? (
        <p className="text-sm text-[var(--text-muted)] py-6 text-center">{t.noTransactions}</p>
      ) : (
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-4 items-end pt-2">
          {months.map(([month, vals]) => {
            const inflowPct = Number((vals.inflow * 100n) / maxCents);
            const outflowPct = Number((vals.outflow * 100n) / maxCents);
            return (
              <div key={month} className="space-y-2">
                <div className="flex items-end justify-center gap-2 h-28 rounded-xl bg-[var(--surface-muted)] p-3">
                  <div
                    className="w-6 rounded-t-md bg-emerald-500 transition-all"
                    style={{ height: `${Math.max(8, inflowPct)}%` }}
                    title={`${t.inflow}: ${formatCentsClient(vals.inflow, "EUR", locale)}`}
                  />
                  <div
                    className="w-6 rounded-t-md bg-[var(--primary)] transition-all"
                    style={{ height: `${Math.max(8, outflowPct)}%` }}
                    title={`${t.outflow}: ${formatCentsClient(vals.outflow, "EUR", locale)}`}
                  />
                </div>
                <div className="text-center">
                  <div className="text-xs font-semibold text-[var(--text)]">{month}</div>
                  <div className="text-[11px] text-[var(--text-muted)]">
                    +{formatCentsClient(vals.inflow, "EUR", locale)} / -
                    {formatCentsClient(vals.outflow, "EUR", locale)}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </Card>
  );
}
