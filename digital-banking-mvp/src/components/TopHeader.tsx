"use client";

import React from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { Globe, LogOut, Moon, ShieldCheck, Sun } from "lucide-react";
import { useApp } from "./AppContext";
import { apiFetch } from "@/lib/client-api";
import { Badge, Button } from "./ui/primitives";

export function TopHeader() {
  const { user, locale, theme, t, setLocale, toggleTheme, refreshAuth } = useApp();
  const router = useRouter();

  async function handleLogout() {
    await apiFetch("/api/auth/logout", { method: "POST" });
    await refreshAuth();
    router.push("/");
  }

  return (
    <header className="sticky top-0 z-30 border-b border-[var(--border)] bg-[var(--surface)]/95 backdrop-blur">
      <div className="bg-amber-500/10 border-b border-amber-500/25 px-4 py-1.5 text-center text-xs font-medium text-[var(--warn)]">
        {t.demoBanner}
      </div>
      <div className="mx-auto flex max-w-6xl items-center justify-between gap-3 px-4 py-3">
        <Link href={user ? "/dashboard" : "/"} className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--primary)] text-white shadow-sm">
            <ShieldCheck className="h-5 w-5" aria-hidden="true" />
          </div>
          <div>
            <span className="text-base font-bold tracking-tight text-[var(--text)]">
              {t.appName}
            </span>
            <span className="ml-2 hidden sm:inline-block">
              <Badge tone="primary">TEST MODE</Badge>
            </span>
          </div>
        </Link>

        <div className="flex items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            aria-label="Toggle language"
            data-testid="locale-toggle"
            onClick={() => void setLocale(locale === "EN" ? "NL" : "EN")}
          >
            <Globe className="h-4 w-4" aria-hidden="true" />
            <span>{locale}</span>
          </Button>

          <Button
            type="button"
            variant="outline"
            size="sm"
            aria-label="Toggle dark mode"
            aria-pressed={theme === "dark"}
            title={theme === "dark" ? t.lightModeLabel : t.darkModeLabel}
            data-testid="theme-toggle"
            onClick={toggleTheme}
          >
            {theme === "dark" ? (
              <Sun className="h-4 w-4" aria-hidden="true" />
            ) : (
              <Moon className="h-4 w-4" aria-hidden="true" />
            )}
          </Button>

          {user && user.role === "ADMIN" && (
            <Link href="/admin">
              <Button type="button" variant="secondary" size="sm" data-testid="nav-admin-link">
                {t.admin}
              </Button>
            </Link>
          )}

          {user && (
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => void handleLogout()}
              data-testid="logout-button"
            >
              <LogOut className="h-4 w-4" aria-hidden="true" />
              <span className="hidden sm:inline">{t.logout}</span>
            </Button>
          )}
        </div>
      </div>
    </header>
  );
}
