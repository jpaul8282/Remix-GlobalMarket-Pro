"use client";

import React, { useState } from "react";
import Image from "next/image";
import { useRouter } from "next/navigation";
import { Download, ShieldCheck, Trash2 } from "lucide-react";
import { useApp } from "./AppContext";
import { Alert, Badge, Button, Card, Input, Label } from "./ui/primitives";
import { apiFetch } from "@/lib/client-api";

export function SecurityGdprPanel() {
  const { user, t, refreshAuth } = useApp();
  const router = useRouter();

  const [qrDataUrl, setQrDataUrl] = useState<string | null>(null);
  const [manualSecret, setManualSecret] = useState<string | null>(null);
  const [verifyCode, setVerifyCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  async function startTotpSetup() {
    setErrorMsg(null);
    setStatusMsg(null);
    setBusy(true);
    try {
      const res = await apiFetch<{ qrDataUrl?: string; secret?: string; error?: string }>(
        "/api/auth/2fa/setup",
        { method: "POST" }
      );
      if (!res.ok || !res.data.qrDataUrl) {
        setErrorMsg(res.data.error || "Unable to initiate 2FA setup");
        return;
      }
      setQrDataUrl(res.data.qrDataUrl);
      setManualSecret(res.data.secret || null);
    } finally {
      setBusy(false);
    }
  }

  async function verifyTotp(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg(null);
    setBusy(true);
    try {
      const res = await apiFetch<{ error?: string }>("/api/auth/2fa/verify", {
        method: "POST",
        body: JSON.stringify({ code: verifyCode, mode: "enable" }),
      });
      if (!res.ok) {
        setErrorMsg(res.data.error || "Invalid authenticator code");
        return;
      }
      setStatusMsg(t.totpActive);
      setQrDataUrl(null);
      setManualSecret(null);
      setVerifyCode("");
      await refreshAuth();
    } finally {
      setBusy(false);
    }
  }

  async function handleGdprErase() {
    if (!window.confirm(t.gdprDeleteConfirm)) return;
    setErrorMsg(null);
    setBusy(true);
    try {
      const res = await apiFetch<{ error?: string }>("/api/user/gdpr", { method: "DELETE" });
      if (!res.ok) {
        setErrorMsg(res.data.error || "Unable to erase account");
        return;
      }
      await refreshAuth();
      router.push("/");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="grid grid-cols-1 lg:grid-cols-2 gap-6 max-w-4xl">
      <Card className="p-6 space-y-4">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <ShieldCheck className="h-5 w-5 text-[var(--primary)]" aria-hidden="true" />
            <h2 className="text-lg font-bold text-[var(--text)]">TOTP 2FA (PSD2 / SCA)</h2>
          </div>
          {user?.totpEnabled && <Badge tone="success">{t.totpActive}</Badge>}
        </div>

        {errorMsg && <Alert tone="danger">{errorMsg}</Alert>}
        {statusMsg && <Alert tone="success">{statusMsg}</Alert>}

        {!user?.totpEnabled && !qrDataUrl && (
          <Button type="button" onClick={() => void startTotpSetup()} disabled={busy} data-testid="setup-2fa-btn">
            {t.enable2fa}
          </Button>
        )}

        {qrDataUrl && (
          <div className="space-y-4">
            <div className="flex flex-col items-center gap-2 rounded-xl border border-[var(--border)] bg-white p-4">
              {/* Data URL generated locally by qrcode library */}
              <Image
                unoptimized
                src={qrDataUrl}
                alt="Authenticator QR Code"
                width={176}
                height={176}
                className="h-44 w-44"
              />
              {manualSecret && (
                <code className="text-xs text-slate-700 break-all">{manualSecret}</code>
              )}
            </div>
            <form onSubmit={(e) => void verifyTotp(e)} className="space-y-3">
              <div>
                <Label htmlFor="totp-activate">{t.totpCode}</Label>
                <Input
                  id="totp-activate"
                  inputMode="numeric"
                  maxLength={6}
                  required
                  value={verifyCode}
                  onChange={(e) => setVerifyCode(e.target.value.replace(/\D/g, ""))}
                  placeholder="123456"
                />
              </div>
              <Button type="submit" disabled={busy} className="w-full">
                {t.verify2fa}
              </Button>
            </form>
          </div>
        )}
      </Card>

      <Card className="p-6 space-y-4">
        <h2 className="text-lg font-bold text-[var(--text)]">GDPR / AVG Controls</h2>
        <p className="text-xs text-[var(--text-muted)]">
          Export your profile, accounts, and transaction records in JSON, or request irreversible PII anonymization once balances are €0.00.
        </p>

        <div className="space-y-3 pt-2">
          <a href="/api/user/gdpr" download className="block">
            <Button type="button" variant="outline" className="w-full">
              <Download className="h-4 w-4" aria-hidden="true" />
              <span>{t.gdprExport}</span>
            </Button>
          </a>

          <Button
            type="button"
            variant="danger"
            className="w-full"
            disabled={busy}
            onClick={() => void handleGdprErase()}
          >
            <Trash2 className="h-4 w-4" aria-hidden="true" />
            <span>{t.gdprDelete}</span>
          </Button>
        </div>
      </Card>
    </div>
  );
}
