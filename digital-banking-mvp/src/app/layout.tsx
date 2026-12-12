import type { Metadata } from "next";
import React from "react";
import { AppProvider } from "@/components/AppContext";
import "./globals.css";

export const metadata: Metadata = {
  title: "NovaBank Demo — Simulated Digital Banking",
  description:
    "Full-stack digital banking demo with double-entry ledger, Stripe test-mode top-ups, and PSD2/SCA 2FA.",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en" suppressHydrationWarning>
      <body className="min-h-screen antialiased">
        <AppProvider>{children}</AppProvider>
      </body>
    </html>
  );
}
