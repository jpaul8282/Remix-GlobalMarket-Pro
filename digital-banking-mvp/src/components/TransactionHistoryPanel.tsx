"use client";

import React, { useCallback, useEffect, useState } from "react";
import { Download, Search } from "lucide-react";
import { useApp } from "./AppContext";
import { Badge, Button, Card, Input, Label, Skeleton } from "./ui/primitives";
import { apiFetch, formatCentsClient } from "@/lib/client-api";
import { parseMajorToCents } from "@/lib/money";

export interface TransactionRow {
  entryId: string;
  transactionId: string;
  accountId: string;
  accountIban: string;
  direction: "DEBIT" | "CREDIT";
  type: "TOPUP" | "INTERNAL_TRANSFER" | "FEE" | "ADMIN_ADJUSTMENT";
  status: string;
  currency: "EUR" | "USD" | "GBP";
  amountCents: string;
  balanceAfterCents: string;
  reference: string;
  flaggedForReview: boolean;
  createdAt: string;
}

export function TransactionHistoryPanel({ refreshSignal }: { refreshSignal: number }) {
  const { locale, t } = useApp();

  const [query, setQuery] = useState("");
  const [currency, setCurrency] = useState("");
  const [type, setType] = useState("");
  const [dateFrom, setDateFrom] = useState("");
  const [dateTo, setDateTo] = useState("");
  const [minAmount, setMinAmount] = useState("");
  const [maxAmount, setMaxAmount] = useState("");
  const [page, setPage] = useState(1);

  const [items, setItems] = useState<TransactionRow[]>([]);
  const [totalPages, setTotalPages] = useState(1);
  const [loading, setLoading] = useState(true);

  const buildParams = useCallback(
    (includeFormatCsv = false) => {
      const sp = new URLSearchParams();
      if (query.trim()) sp.set("q", query.trim());
      if (currency) sp.set("currency", currency);
      if (type) sp.set("type", type);
      if (dateFrom) sp.set("dateFrom", dateFrom);
      if (dateTo) sp.set("dateTo", dateTo);
      const minCents = minAmount ? parseMajorToCents(minAmount) : null;
      const maxCents = maxAmount ? parseMajorToCents(maxAmount) : null;
      if (minCents !== null) sp.set("minAmountCents", minCents.toString());
      if (maxCents !== null) sp.set("maxAmountCents", maxCents.toString());
      sp.set("page", String(page));
      sp.set("pageSize", "10");
      if (includeFormatCsv) sp.set("format", "csv");
      return sp.toString();
    },
    [query, currency, type, dateFrom, dateTo, minAmount, maxAmount, page]
  );

  const loadHistory = useCallback(async () => {
    setLoading(true);
    try {
      const res = await apiFetch<{
        items: TransactionRow[];
        totalPages: number;
      }>(`/api/transactions?${buildParams(false)}`);
      if (res.ok) {
        setItems(res.data.items || []);
        setTotalPages(res.data.totalPages || 1);
      }
    } finally {
      setLoading(false);
    }
  }, [buildParams]);

  useEffect(() => {
    void loadHistory();
  }, [loadHistory, refreshSignal]);

  const exportUrl = `/api/transactions?${buildParams(true)}`;

  return (
    <Card className="p-5 sm:p-6 space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-bold text-[var(--text)]">{t.history}</h2>
        <a href={exportUrl} download data-testid="export-csv-link">
          <Button type="button" variant="outline" size="sm">
            <Download className="h-4 w-4" aria-hidden="true" />
            <span>{t.exportCsv}</span>
          </Button>
        </a>
      </div>

      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
        <div>
          <Label htmlFor="tx-search">{t.searchPlaceholder}</Label>
          <div className="relative">
            <Search
              className="h-4 w-4 text-[var(--text-muted)] absolute left-3 top-3.5"
              aria-hidden="true"
            />
            <Input
              id="tx-search"
              className="pl-9"
              value={query}
              onChange={(e) => {
                setPage(1);
                setQuery(e.target.value);
              }}
              placeholder={t.searchPlaceholder}
              data-testid="history-search"
            />
          </div>
        </div>

        <div>
          <Label htmlFor="tx-currency">Currency</Label>
          <select
            id="tx-currency"
            value={currency}
            onChange={(e) => {
              setPage(1);
              setCurrency(e.target.value);
            }}
            className="w-full h-11 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 text-sm text-[var(--text)]"
          >
            <option value="">{t.allCurrencies}</option>
            <option value="EUR">EUR</option>
            <option value="USD">USD</option>
            <option value="GBP">GBP</option>
          </select>
        </div>

        <div>
          <Label htmlFor="tx-type">Type</Label>
          <select
            id="tx-type"
            value={type}
            onChange={(e) => {
              setPage(1);
              setType(e.target.value);
            }}
            className="w-full h-11 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 text-sm text-[var(--text)]"
          >
            <option value="">{t.allTypes}</option>
            <option value="TOPUP">TOPUP</option>
            <option value="INTERNAL_TRANSFER">INTERNAL_TRANSFER</option>
          </select>
        </div>

        <div className="grid grid-cols-2 gap-2">
          <div>
            <Label htmlFor="tx-from">From</Label>
            <Input
              id="tx-from"
              type="date"
              value={dateFrom}
              onChange={(e) => {
                setPage(1);
                setDateFrom(e.target.value);
              }}
            />
          </div>
          <div>
            <Label htmlFor="tx-to">To</Label>
            <Input
              id="tx-to"
              type="date"
              value={dateTo}
              onChange={(e) => {
                setPage(1);
                setDateTo(e.target.value);
              }}
            />
          </div>
        </div>

        <div>
          <Label htmlFor="tx-min">Min Amount</Label>
          <Input
            id="tx-min"
            inputMode="decimal"
            placeholder="0.00"
            value={minAmount}
            onChange={(e) => {
              setPage(1);
              setMinAmount(e.target.value);
            }}
          />
        </div>

        <div>
          <Label htmlFor="tx-max">Max Amount</Label>
          <Input
            id="tx-max"
            inputMode="decimal"
            placeholder="5000.00"
            value={maxAmount}
            onChange={(e) => {
              setPage(1);
              setMaxAmount(e.target.value);
            }}
          />
        </div>
      </div>

      {loading ? (
        <div className="space-y-3">
          <Skeleton className="h-14 w-full" />
          <Skeleton className="h-14 w-full" />
          <Skeleton className="h-14 w-full" />
        </div>
      ) : items.length === 0 ? (
        <div className="rounded-xl border border-dashed border-[var(--border)] py-10 text-center text-sm text-[var(--text-muted)]">
          {t.noTransactions}
        </div>
      ) : (
        <div className="divide-y divide-[var(--border)]">
          {items.map((row) => {
            const signed = row.direction === "DEBIT" ? `-${row.amountCents}` : row.amountCents;
            return (
              <div
                key={row.entryId}
                className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 py-3.5"
                data-testid="history-row"
              >
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm font-semibold text-[var(--text)]">
                      {row.reference || row.type}
                    </span>
                    <Badge tone={row.type === "TOPUP" ? "success" : "primary"}>{row.type}</Badge>
                    {row.flaggedForReview && <Badge tone="warn">FLAGGED</Badge>}
                  </div>
                  <div className="text-xs text-[var(--text-muted)] font-mono">
                    {new Date(row.createdAt).toLocaleString(locale === "NL" ? "nl-NL" : "en-US")} •{" "}
                    {row.accountIban}
                  </div>
                </div>
                <div className="text-left sm:text-right">
                  <div
                    className={`text-sm font-bold ${
                      row.direction === "CREDIT" ? "text-[var(--success)]" : "text-[var(--text)]"
                    }`}
                  >
                    {row.direction === "CREDIT" ? "+" : ""}
                    {formatCentsClient(signed, row.currency, locale)}
                  </div>
                  <div className="text-xs text-[var(--text-muted)]">
                    Bal: {formatCentsClient(row.balanceAfterCents, row.currency, locale)}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}

      <div className="flex items-center justify-between pt-2 border-t border-[var(--border)]">
        <span className="text-xs text-[var(--text-muted)]">
          {t.page} {page} / {totalPages}
        </span>
        <div className="flex gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={page <= 1}
            onClick={() => setPage((p) => Math.max(1, p - 1))}
          >
            {t.previous}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={page >= totalPages}
            onClick={() => setPage((p) => p + 1)}
          >
            {t.next}
          </Button>
        </div>
      </div>
    </Card>
  );
}
