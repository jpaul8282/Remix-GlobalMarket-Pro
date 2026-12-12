"use client";

function readCookie(name: string): string | null {
  if (typeof document === "undefined") return null;
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const match = document.cookie.match(new RegExp(`(?:^|; )${escaped}=([^;]*)`));
  return match?.[1] ? decodeURIComponent(match[1]) : null;
}

export async function ensureCsrfToken(): Promise<string> {
  const existing = readCookie("novabank_csrf");
  if (existing) return existing;
  const res = await fetch("/api/auth/csrf", { credentials: "same-origin" });
  const data = (await res.json()) as { csrfToken?: string };
  return data.csrfToken || readCookie("novabank_csrf") || "";
}

export async function apiFetch<T>(
  url: string,
  options: RequestInit = {}
): Promise<{ ok: boolean; status: number; data: T }> {
  const method = (options.method || "GET").toUpperCase();
  const headers = new Headers(options.headers);

  if (!headers.has("Content-Type") && options.body) {
    headers.set("Content-Type", "application/json");
  }

  if (method !== "GET" && method !== "HEAD" && method !== "OPTIONS") {
    const csrfToken = await ensureCsrfToken();
    headers.set("X-CSRF-Token", csrfToken);
  }

  const res = await fetch(url, {
    ...options,
    credentials: "same-origin",
    headers,
  });

  const contentType = res.headers.get("content-type") || "";
  const data = contentType.includes("application/json")
    ? ((await res.json()) as T)
    : ({} as T);

  return { ok: res.ok, status: res.status, data };
}

export function formatCentsClient(
  centsInput: string | number | bigint,
  currency: "EUR" | "USD" | "GBP",
  locale: "EN" | "NL" = "EN"
): string {
  const cents = typeof centsInput === "bigint" ? centsInput : BigInt(centsInput);
  const isNegative = cents < 0n;
  const abs = isNegative ? -cents : cents;
  const major = abs / 100n;
  const minor = abs % 100n;
  const formattedMajor = new Intl.NumberFormat(locale === "NL" ? "nl-NL" : "en-US").format(major);
  const decSep = locale === "NL" ? "," : ".";
  const symbol = currency === "EUR" ? "€" : currency === "GBP" ? "£" : "$";
  return `${isNegative ? "-" : ""}${symbol}${formattedMajor}${decSep}${minor.toString().padStart(2, "0")}`;
}
