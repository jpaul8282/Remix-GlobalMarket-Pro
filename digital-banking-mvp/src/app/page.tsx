"use client";

import React, { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { Lock, ShieldCheck, UserPlus } from "lucide-react";
import { useApp } from "@/components/AppContext";
import { TopHeader } from "@/components/TopHeader";
import { Alert, Button, Card, Input, Label } from "@/components/ui/primitives";
import { apiFetch } from "@/lib/client-api";

export default function AuthPage() {
  const { user, loadingAuth, locale, t, refreshAuth } = useApp();
  const router = useRouter();

  const [mode, setMode] = useState<"login" | "register">("login");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [fullName, setFullName] = useState("");
  const [totpCode, setTotpCode] = useState("");
  const [requiresTwoFactor, setRequiresTwoFactor] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  useEffect(() => {
    if (!loadingAuth && user) {
      router.replace("/dashboard");
    }
  }, [loadingAuth, user, router]);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg(null);
    setSubmitting(true);

    try {
      if (mode === "register") {
        const res = await apiFetch<{ error?: string }>("/api/auth/register", {
          method: "POST",
          body: JSON.stringify({
            email,
            password,
            fullName,
            preferredLocale: locale,
          }),
        });
        if (!res.ok) {
          setErrorMsg(res.data.error || "Registration failed");
          return;
        }
        await refreshAuth();
        router.push("/dashboard");
        return;
      }

      const res = await apiFetch<{
        requiresTwoFactor?: boolean;
        error?: string;
        user?: unknown;
      }>("/api/auth/login", {
        method: "POST",
        body: JSON.stringify({
          email,
          password,
          totpCode: requiresTwoFactor ? totpCode : undefined,
        }),
      });

      if (!res.ok) {
        setErrorMsg(res.data.error || "Sign in failed");
        return;
      }

      if (res.data.requiresTwoFactor) {
        setRequiresTwoFactor(true);
        return;
      }

      await refreshAuth();
      router.push("/dashboard");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="min-h-screen flex flex-col">
      <TopHeader />
      <main className="flex-1 flex items-center justify-center p-4 sm:p-8">
        <div className="w-full max-w-md space-y-6">
          <div className="text-center space-y-2">
            <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-[var(--text)]">
              {t.appName}
            </h1>
            <p className="text-sm text-[var(--text-muted)]">
              {locale === "NL"
                ? "Dubbel boekhouden grootboek • Stripe Testmodus • TOTP 2FA"
                : "Double-entry ledger • Stripe Test Mode • TOTP 2FA"}
            </p>
          </div>

          <Card className="p-6 space-y-5">
            <div className="grid grid-cols-2 gap-2 rounded-xl bg-[var(--surface-muted)] p-1">
              <button
                type="button"
                data-testid="tab-signin"
                onClick={() => {
                  setMode("login");
                  setErrorMsg(null);
                  setRequiresTwoFactor(false);
                }}
                className={`h-9 rounded-lg text-sm font-semibold transition cursor-pointer ${
                  mode === "login"
                    ? "bg-[var(--surface)] text-[var(--text)] shadow-sm"
                    : "text-[var(--text-muted)]"
                }`}
              >
                {t.signIn}
              </button>
              <button
                type="button"
                data-testid="tab-register"
                onClick={() => {
                  setMode("register");
                  setErrorMsg(null);
                  setRequiresTwoFactor(false);
                }}
                className={`h-9 rounded-lg text-sm font-semibold transition cursor-pointer ${
                  mode === "register"
                    ? "bg-[var(--surface)] text-[var(--text)] shadow-sm"
                    : "text-[var(--text-muted)]"
                }`}
              >
                {t.register}
              </button>
            </div>

            {errorMsg && <Alert tone="danger">{errorMsg}</Alert>}
            {requiresTwoFactor && <Alert tone="info">{t.totpPrompt}</Alert>}

            <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
              {mode === "register" && (
                <div>
                  <Label htmlFor="fullName">{t.fullName}</Label>
                  <Input
                    id="fullName"
                    name="fullName"
                    type="text"
                    required
                    value={fullName}
                    onChange={(e) => setFullName(e.target.value)}
                    placeholder="Sanne de Vries"
                    data-testid="register-fullname"
                  />
                </div>
              )}

              <div>
                <Label htmlFor="email">{t.email}</Label>
                <Input
                  id="email"
                  name="email"
                  type="email"
                  autoComplete="email"
                  required
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="sanne@novabank.demo"
                  data-testid="auth-email"
                />
              </div>

              <div>
                <Label htmlFor="password">{t.password}</Label>
                <Input
                  id="password"
                  name="password"
                  type="password"
                  autoComplete={mode === "register" ? "new-password" : "current-password"}
                  required
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="••••••••••••"
                  data-testid="auth-password"
                />
                {mode === "register" && (
                  <p className="mt-1 text-xs text-[var(--text-muted)]">
                    {locale === "NL"
                      ? "Min. 10 tekens met hoofdletter, kleine letter en cijfer."
                      : "Min. 10 chars with uppercase, lowercase, and a number."}
                  </p>
                )}
              </div>

              {mode === "login" && requiresTwoFactor && (
                <div>
                  <Label htmlFor="totpCode">{t.totpCode}</Label>
                  <Input
                    id="totpCode"
                    name="totpCode"
                    type="text"
                    inputMode="numeric"
                    maxLength={6}
                    required
                    value={totpCode}
                    onChange={(e) => setTotpCode(e.target.value.replace(/\D/g, ""))}
                    placeholder="123456"
                    data-testid="auth-totp"
                  />
                </div>
              )}

              <Button
                type="submit"
                size="lg"
                className="w-full"
                disabled={submitting}
                data-testid="auth-submit"
              >
                {mode === "register" ? (
                  <>
                    <UserPlus className="h-4 w-4" aria-hidden="true" />
                    <span>{t.submitRegister}</span>
                  </>
                ) : (
                  <>
                    <Lock className="h-4 w-4" aria-hidden="true" />
                    <span>{t.submitLogin}</span>
                  </>
                )}
              </Button>
            </form>

            <div className="pt-2 border-t border-[var(--border)] flex items-center gap-2 text-xs text-[var(--text-muted)]">
              <ShieldCheck className="h-4 w-4 text-[var(--success)] shrink-0" aria-hidden="true" />
              <span>
                {locale === "NL"
                  ? "Beveiligd met Argon2id, httpOnly-sessiecookies en CSRF-validatie."
                  : "Protected with Argon2id, httpOnly session cookies, and CSRF validation."}
              </span>
            </div>
          </Card>
        </div>
      </main>
    </div>
  );
}
