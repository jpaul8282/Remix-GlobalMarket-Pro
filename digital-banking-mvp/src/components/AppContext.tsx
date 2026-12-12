"use client";

import React, { createContext, useCallback, useContext, useEffect, useState } from "react";
import { apiFetch } from "@/lib/client-api";
import { getDictionary, Locale } from "@/lib/i18n";

export interface SessionUser {
  id: string;
  email: string;
  fullName: string;
  role: "CUSTOMER" | "ADMIN";
  preferredLocale: Locale;
  totpEnabled: boolean;
  isFrozen: boolean;
}

interface AppContextValue {
  user: SessionUser | null;
  loadingAuth: boolean;
  locale: Locale;
  theme: "light" | "dark";
  t: ReturnType<typeof getDictionary>;
  refreshAuth: () => Promise<void>;
  setLocale: (next: Locale) => Promise<void>;
  toggleTheme: () => void;
}

const AppContext = createContext<AppContextValue | null>(null);

export function AppProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<SessionUser | null>(null);
  const [loadingAuth, setLoadingAuth] = useState(true);
  const [locale, setLocaleState] = useState<Locale>("EN");
  const [theme, setTheme] = useState<"light" | "dark">("light");

  const refreshAuth = useCallback(async () => {
    setLoadingAuth(true);
    try {
      const res = await apiFetch<{
        authenticated: boolean;
        user: SessionUser | null;
      }>("/api/auth/me");
      if (res.ok && res.data.authenticated && res.data.user) {
        setUser(res.data.user);
        setLocaleState(res.data.user.preferredLocale || "EN");
      } else {
        setUser(null);
      }
    } finally {
      setLoadingAuth(false);
    }
  }, []);

  useEffect(() => {
    void refreshAuth();
    if (typeof window === "undefined") return;
    const savedTheme = window.localStorage.getItem("novabank_theme");
    const prefersDark =
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-color-scheme: dark)").matches;
    const initialTheme: "light" | "dark" =
      savedTheme === "dark" || savedTheme === "light"
        ? savedTheme
        : prefersDark
          ? "dark"
          : "light";
    setTheme(initialTheme);
    document.documentElement.classList.toggle("dark", initialTheme === "dark");
    document.documentElement.style.colorScheme = initialTheme;
  }, [refreshAuth]);

  const setLocale = useCallback(
    async (next: Locale) => {
      setLocaleState(next);
      if (user) {
        await apiFetch("/api/user/preferences", {
          method: "PATCH",
          body: JSON.stringify({ preferredLocale: next }),
        });
      }
    },
    [user]
  );

  const toggleTheme = useCallback(() => {
    const next: "light" | "dark" = theme === "light" ? "dark" : "light";
    setTheme(next);
    if (typeof document !== "undefined") {
      document.documentElement.classList.toggle("dark", next === "dark");
      document.documentElement.style.colorScheme = next;
    }
    if (typeof window !== "undefined") {
      window.localStorage.setItem("novabank_theme", next);
    }
  }, [theme]);

  return (
    <AppContext.Provider
      value={{
        user,
        loadingAuth,
        locale,
        theme,
        t: getDictionary(locale),
        refreshAuth,
        setLocale,
        toggleTheme,
      }}
    >
      {children}
    </AppContext.Provider>
  );
}

export function useApp() {
  const ctx = useContext(AppContext);
  if (!ctx) throw new Error("useApp must be used inside AppProvider");
  return ctx;
}
