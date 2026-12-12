"use client";

import React, { Suspense, useCallback, useEffect, useState } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { Copy, PlusCircle } from "lucide-react";
import { useApp } from "@/components/AppContext";
import { TopHeader } from "@/components/TopHeader";
import { SpendingChart } from "@/components/SpendingChart";
import { AccountItem, TransferWizard } from "@/components/TransferWizard";
import { StripeTopUpCard } from "@/components/StripeTopUpCard";
import { TransactionHistoryPanel, TransactionRow } from "@/components/TransactionHistoryPanel";
import { VirtualCardItem, VirtualCardPanel } from "@/components/VirtualCardPanel";
import { SecurityGdprPanel } from "@/components/SecurityGdprPanel";
import { Alert, Badge, Button, Card, Skeleton } from "@/components/ui/primitives";
import { apiFetch, formatCentsClient } from "@/lib/client-api";

type TabKey = "overview" | "topup" | "transfer" | "history" | "card" | "security";

function DashboardContent() {
  const { user, loadingAuth, locale, t } = useApp();
  const router = useRouter();
  const searchParams = useSearchParams();

  const [tab, setTab] = useState<TabKey>("overview");
  const [accounts, setAccounts] = useState<AccountItem[]>([]);
  const [recentTxns, setRecentTxns] = useState<TransactionRow[]>([]);
  const [cards, setCards] = useState<VirtualCardItem[]>([]);
  const [loadingData, setLoadingData] = useState(true);
  const [refreshSignal, setRefreshSignal] = useState(0);
  const [copiedIban, setCopiedIban] = useState<string | null>(null);
  const [topUpStatusNotice, setTopUpStatusNotice] = useState<string | null>(null);
  const [subAccountError, setSubAccountError] = useState<string | null>(null);

  useEffect(() => {
    if (!loadingAuth && !user) {
      router.replace("/");
    }
  }, [loadingAuth, user, router]);

  const loadWorkspace = useCallback(async () => {
    if (!user) return;
    setLoadingData(true);
    try {
      const [accRes, txRes, cardRes] = await Promise.all([
        apiFetch<{ accounts: AccountItem[] }>("/api/accounts"),
        apiFetch<{ items: TransactionRow[] }>("/api/transactions?page=1&pageSize=20"),
        apiFetch<{ cards: VirtualCardItem[] }>("/api/cards"),
      ]);
      if (accRes.ok) setAccounts(accRes.data.accounts || []);
      if (txRes.ok) setRecentTxns(txRes.data.items || []);
      if (cardRes.ok) setCards(cardRes.data.cards || []);
      setRefreshSignal((s) => s + 1);
    } finally {
      setLoadingData(false);
    }
  }, [user]);

  useEffect(() => {
    void loadWorkspace();
  }, [loadWorkspace]);

  // Poll verified webhook status when returning from Stripe Test Checkout
  useEffect(() => {
    const topupParam = searchParams.get("topup");
    const sessionId = searchParams.get("session_id");
    if (topupParam !== "pending" || !sessionId || !user) return;

    let cancelled = false;
    setTopUpStatusNotice(t.topUpPending);

    async function poll() {
      for (let attempt = 0; attempt < 10; attempt++) {
        if (cancelled) return;
        const res = await apiFetch<{ credited: boolean }>(
          `/api/topups/status?sessionId=${encodeURIComponent(sessionId!)}`
        );
        if (res.ok && res.data.credited) {
          setTopUpStatusNotice(t.topUpSettled);
          await loadWorkspace();
          return;
        }
        await new Promise((r) => setTimeout(r, 1500));
      }
    }

    void poll();
    return () => {
      cancelled = true;
    };
  }, [searchParams, user, t.topUpPending, t.topUpSettled, loadWorkspace]);

  async function openSubAccount(currency: "USD" | "GBP") {
    setSubAccountError(null);
    const res = await apiFetch<{ error?: string }>("/api/accounts", {
      method: "POST",
      body: JSON.stringify({ currency }),
    });
    if (!res.ok) {
      setSubAccountError(res.data.error || "Could not open sub-account");
      return;
    }
    await loadWorkspace();
  }

  function handleCopyIban(iban: string) {
    void navigator.clipboard?.writeText(iban);
    setCopiedIban(iban);
    setTimeout(() => setCopiedIban(null), 2000);
  }

  const eurAccount = accounts.find((a) => a.currency === "EUR");
  const hasUsd = accounts.some((a) => a.currency === "USD");
  const hasGbp = accounts.some((a) => a.currency === "GBP");

  const navTabs: Array<{ key: TabKey; label: string }> = [
    { key: "overview", label: t.dashboard },
    { key: "topup", label: t.topUp },
    { key: "transfer", label: t.transfer },
    { key: "history", label: t.history },
    { key: "card", label: t.card },
    { key: "security", label: t.security },
  ];

  return (
    <div className="min-h-screen flex flex-col">
      <TopHeader />

      <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-6 space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className="text-xl sm:text-2xl font-bold text-[var(--text)]">
              {user ? `Hi, ${user.fullName}` : t.loading}
            </h1>
            <p className="text-xs text-[var(--text-muted)]">{user?.email}</p>
          </div>

          <nav aria-label="Banking sections" className="flex flex-wrap gap-1.5">
            {navTabs.map((item) => (
              <Button
                key={item.key}
                type="button"
                size="sm"
                variant={tab === item.key ? "primary" : "outline"}
                onClick={() => setTab(item.key)}
                data-testid={`nav-tab-${item.key}`}
              >
                {item.label}
              </Button>
            ))}
          </nav>
        </div>

        {topUpStatusNotice && <Alert tone="success">{topUpStatusNotice}</Alert>}
        {subAccountError && <Alert tone="danger">{subAccountError}</Alert>}

        {tab === "overview" && (
          <div className="space-y-6">
            <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
              {loadingData ? (
                <>
                  <Skeleton className="h-36 w-full" />
                  <Skeleton className="h-36 w-full" />
                  <Skeleton className="h-36 w-full" />
                </>
              ) : (
                accounts.map((acc) => (
                  <Card key={acc.id} className="p-5 flex flex-col justify-between gap-4">
                    <div className="flex items-center justify-between">
                      <span className="text-xs font-bold uppercase tracking-wider text-[var(--text-muted)]">
                        {acc.currency} • {acc.accountType}
                      </span>
                      {acc.isFrozen && <Badge tone="warn">FROZEN</Badge>}
                    </div>
                    <div
                      className="text-2xl font-extrabold text-[var(--text)]"
                      data-testid={`balance-${acc.currency}`}
                    >
                      {formatCentsClient(acc.balanceCents, acc.currency, locale)}
                    </div>
                    <div className="flex items-center justify-between gap-2 text-xs text-[var(--text-muted)]">
                      <span className="font-mono truncate" data-testid={`iban-${acc.currency}`}>
                        {acc.iban}
                      </span>
                      <button
                        type="button"
                        onClick={() => handleCopyIban(acc.iban)}
                        className="inline-flex items-center gap-1 text-[var(--primary)] font-semibold shrink-0 cursor-pointer"
                      >
                        <Copy className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>{copiedIban === acc.iban ? t.copied : t.copyIban}</span>
                      </button>
                    </div>
                  </Card>
                ))
              )}

              {!loadingData && (!hasUsd || !hasGbp) && (
                <Card className="p-5 border-dashed flex flex-col justify-center gap-3">
                  <div className="text-xs font-bold uppercase text-[var(--text-muted)]">
                    {t.openSubAccount}
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {!hasUsd && (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => void openSubAccount("USD")}
                        data-testid="open-usd-btn"
                      >
                        <PlusCircle className="h-4 w-4" aria-hidden="true" />
                        <span>USD</span>
                      </Button>
                    )}
                    {!hasGbp && (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => void openSubAccount("GBP")}
                        data-testid="open-gbp-btn"
                      >
                        <PlusCircle className="h-4 w-4" aria-hidden="true" />
                        <span>GBP</span>
                      </Button>
                    )}
                  </div>
                </Card>
              )}
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
              <SpendingChart items={recentTxns} />

              <Card className="p-5 space-y-4">
                <div className="flex items-center justify-between">
                  <h2 className="text-sm font-bold text-[var(--text)]">{t.recentTransactions}</h2>
                  {eurAccount && (
                    <Button type="button" size="sm" variant="ghost" onClick={() => setTab("history")}>
                      {t.history} →
                    </Button>
                  )}
                </div>

                {loadingData ? (
                  <Skeleton className="h-28 w-full" />
                ) : recentTxns.length === 0 ? (
                  <p className="text-sm text-[var(--text-muted)] py-6 text-center">
                    {t.noTransactions}
                  </p>
                ) : (
                  <div className="divide-y divide-[var(--border)]">
                    {recentTxns.slice(0, 5).map((item) => (
                      <div key={item.entryId} className="py-2.5 flex items-center justify-between text-sm">
                        <div className="truncate pr-3">
                          <div className="font-medium text-[var(--text)] truncate">
                            {item.reference || item.type}
                          </div>
                          <div className="text-xs text-[var(--text-muted)]">
                            {new Date(item.createdAt).toLocaleDateString(
                              locale === "NL" ? "nl-NL" : "en-US"
                            )}
                          </div>
                        </div>
                        <div
                          className={`font-bold shrink-0 ${
                            item.direction === "CREDIT"
                              ? "text-[var(--success)]"
                              : "text-[var(--text)]"
                          }`}
                        >
                          {item.direction === "CREDIT" ? "+" : "-"}
                          {formatCentsClient(item.amountCents, item.currency, locale)}
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </Card>
            </div>
          </div>
        )}

        {tab === "topup" && <StripeTopUpCard accounts={accounts} />}
        {tab === "transfer" && <TransferWizard accounts={accounts} onCompleted={loadWorkspace} />}
        {tab === "history" && <TransactionHistoryPanel refreshSignal={refreshSignal} />}
        {tab === "card" && <VirtualCardPanel cards={cards} onUpdated={loadWorkspace} />}
        {tab === "security" && <SecurityGdprPanel />}
      </main>
    </div>
  );
}

export default function DashboardPage() {
  return (
    <Suspense fallback={<div className="p-8 text-sm">Loading...</div>}>
      <DashboardContent />
    </Suspense>
  );
}
