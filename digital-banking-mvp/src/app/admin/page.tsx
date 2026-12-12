"use client";

import React, { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { AlertTriangle, CheckCircle2, ShieldAlert, Snowflake, Unlock } from "lucide-react";
import { useApp } from "@/components/AppContext";
import { TopHeader } from "@/components/TopHeader";
import { Alert, Badge, Button, Card, Skeleton } from "@/components/ui/primitives";
import { apiFetch, formatCentsClient } from "@/lib/client-api";

interface AdminUserRow {
  id: string;
  email: string;
  fullName: string;
  role: "CUSTOMER" | "ADMIN";
  totpEnabled: boolean;
  isFrozen: boolean;
  failedLoginAttempts: number;
  accounts: Array<{
    id: string;
    iban: string;
    currency: "EUR" | "USD" | "GBP";
    balanceCents: string;
    isFrozen: boolean;
  }>;
}

interface FlaggedTxRow {
  id: string;
  type: string;
  currency: "EUR" | "USD" | "GBP";
  amountCents: string;
  reference: string;
  flagReason: string | null;
  createdAt: string;
  initiator: { email: string; fullName: string } | null;
}

interface AuditLogRow {
  id: string;
  action: string;
  severity: "INFO" | "WARN" | "CRITICAL";
  actorEmail: string | null;
  targetEmail: string | null;
  ipAddress: string | null;
  integrityHash: string;
  createdAt: string;
}

export default function AdminPage() {
  const { user, loadingAuth, locale } = useApp();
  const [users, setUsers] = useState<AdminUserRow[]>([]);
  const [flagged, setFlagged] = useState<FlaggedTxRow[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const loadAdminData = useCallback(async () => {
    setLoading(true);
    setErrorMsg(null);
    try {
      const res = await apiFetch<{
        users: AdminUserRow[];
        flaggedTransactions: FlaggedTxRow[];
        auditLogs: AuditLogRow[];
        error?: string;
      }>("/api/admin/overview");

      if (!res.ok) {
        setErrorMsg(res.data.error || "Unable to load admin console");
        return;
      }
      setUsers(res.data.users || []);
      setFlagged(res.data.flaggedTransactions || []);
      setAuditLogs(res.data.auditLogs || []);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!loadingAuth && user?.role === "ADMIN") {
      void loadAdminData();
    } else if (!loadingAuth) {
      setLoading(false);
    }
  }, [loadingAuth, user, loadAdminData]);

  async function toggleUserFreeze(targetUser: AdminUserRow) {
    const res = await apiFetch<{ error?: string }>(
      `/api/admin/overview?userId=${encodeURIComponent(targetUser.id)}`,
      {
        method: "PATCH",
        body: JSON.stringify({ freeze: !targetUser.isFrozen }),
      }
    );
    if (!res.ok) {
      setErrorMsg(res.data.error || "Failed to update freeze state");
      return;
    }
    await loadAdminData();
  }

  async function clearFlaggedTx(txId: string) {
    const res = await apiFetch<{ error?: string }>("/api/admin/flagged", {
      method: "POST",
      body: JSON.stringify({ transactionId: txId, clearFlag: true, note: "Reviewed by admin" }),
    });
    if (!res.ok) {
      setErrorMsg(res.data.error || "Failed to review transaction");
      return;
    }
    await loadAdminData();
  }

  if (!loadingAuth && user?.role !== "ADMIN") {
    return (
      <div className="min-h-screen flex flex-col">
        <TopHeader />
        <main className="mx-auto max-w-xl w-full p-6">
          <Alert tone="danger">Administrator privileges are required to access this console.</Alert>
          <div className="mt-4">
            <Link href="/dashboard">
              <Button variant="outline">Back to Dashboard</Button>
            </Link>
          </div>
        </main>
      </div>
    );
  }

  return (
    <div className="min-h-screen flex flex-col">
      <TopHeader />
      <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-6 space-y-6">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <ShieldAlert className="h-6 w-6 text-[var(--primary)]" aria-hidden="true" />
            <h1 className="text-2xl font-bold text-[var(--text)]">Compliance & Admin Console</h1>
          </div>
          <Link href="/dashboard">
            <Button variant="outline" size="sm">
              Customer View
            </Button>
          </Link>
        </div>

        {errorMsg && <Alert tone="danger">{errorMsg}</Alert>}

        {loading ? (
          <div className="space-y-4">
            <Skeleton className="h-40 w-full" />
            <Skeleton className="h-40 w-full" />
          </div>
        ) : (
          <>
            <Card className="p-5 space-y-4">
              <div className="flex items-center justify-between">
                <h2 className="text-base font-bold text-[var(--text)]">
                  Flagged Transactions (&gt;€5,000 or &gt;5 tx / 10 min)
                </h2>
                <Badge tone={flagged.length > 0 ? "warn" : "success"}>
                  {flagged.length} Open
                </Badge>
              </div>
              {flagged.length === 0 ? (
                <p className="text-sm text-[var(--text-muted)]">No flagged transactions pending review.</p>
              ) : (
                <div className="divide-y divide-[var(--border)]">
                  {flagged.map((tx) => (
                    <div
                      key={tx.id}
                      className="py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
                    >
                      <div className="space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <AlertTriangle className="h-4 w-4 text-[var(--warn)]" aria-hidden="true" />
                          <span className="font-bold text-sm">
                            {formatCentsClient(tx.amountCents, tx.currency, locale)}
                          </span>
                          <Badge tone="warn">{tx.flagReason || "FLAGGED"}</Badge>
                        </div>
                        <div className="text-xs text-[var(--text-muted)]">
                          {tx.initiator?.fullName} ({tx.initiator?.email}) • {tx.reference || tx.type}
                        </div>
                      </div>
                      <Button size="sm" variant="outline" onClick={() => void clearFlaggedTx(tx.id)}>
                        <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
                        <span>Mark Reviewed</span>
                      </Button>
                    </div>
                  ))}
                </div>
              )}
            </Card>

            <Card className="p-5 space-y-4">
              <h2 className="text-base font-bold text-[var(--text)]">User Directory & Freeze Controls</h2>
              <div className="divide-y divide-[var(--border)]">
                {users.map((u) => (
                  <div
                    key={u.id}
                    className="py-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
                  >
                    <div className="space-y-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-semibold text-sm">{u.fullName}</span>
                        <Badge tone={u.role === "ADMIN" ? "primary" : "neutral"}>{u.role}</Badge>
                        {u.totpEnabled && <Badge tone="success">2FA</Badge>}
                        {u.isFrozen && <Badge tone="danger">FROZEN</Badge>}
                      </div>
                      <div className="text-xs text-[var(--text-muted)]">{u.email}</div>
                      <div className="flex flex-wrap gap-3 text-xs font-mono text-[var(--text-muted)]">
                        {u.accounts.map((acc) => (
                          <span key={acc.id}>
                            {acc.iban}: {formatCentsClient(acc.balanceCents, acc.currency, locale)}
                          </span>
                        ))}
                      </div>
                    </div>
                    {u.role !== "ADMIN" && (
                      <Button
                        size="sm"
                        variant={u.isFrozen ? "primary" : "danger"}
                        onClick={() => void toggleUserFreeze(u)}
                        data-testid={`admin-freeze-${u.email}`}
                      >
                        {u.isFrozen ? (
                          <>
                            <Unlock className="h-4 w-4" aria-hidden="true" />
                            <span>Unfreeze</span>
                          </>
                        ) : (
                          <>
                            <Snowflake className="h-4 w-4" aria-hidden="true" />
                            <span>Freeze</span>
                          </>
                        )}
                      </Button>
                    )}
                  </div>
                ))}
              </div>
            </Card>

            <Card className="p-5 space-y-4">
              <h2 className="text-base font-bold text-[var(--text)]">Immutable Audit Log</h2>
              <div className="divide-y divide-[var(--border)] max-h-96 overflow-y-auto">
                {auditLogs.map((log) => (
                  <div key={log.id} className="py-2.5 flex flex-col sm:flex-row sm:items-center justify-between gap-1 text-xs">
                    <div className="space-y-0.5">
                      <div className="flex items-center gap-2">
                        <Badge
                          tone={
                            log.severity === "CRITICAL"
                              ? "danger"
                              : log.severity === "WARN"
                              ? "warn"
                              : "neutral"
                          }
                        >
                          {log.severity}
                        </Badge>
                        <span className="font-semibold text-[var(--text)]">{log.action}</span>
                      </div>
                      <div className="text-[var(--text-muted)]">
                        Actor: {log.actorEmail ?? "system"} • Target: {log.targetEmail ?? "n/a"} • IP:{" "}
                        {log.ipAddress ?? "n/a"}
                      </div>
                    </div>
                    <div className="text-[var(--text-muted)] font-mono">
                      {new Date(log.createdAt).toLocaleString()} • #{log.integrityHash.slice(0, 10)}
                    </div>
                  </div>
                ))}
              </div>
            </Card>
          </>
        )}
      </main>
    </div>
  );
}
