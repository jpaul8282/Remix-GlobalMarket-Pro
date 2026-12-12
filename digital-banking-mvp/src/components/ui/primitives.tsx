"use client";

import React from "react";
import { clsx } from "clsx";
import { twMerge } from "tailwind-merge";

export function cn(...inputs: Array<string | undefined | null | false>) {
  return twMerge(clsx(inputs));
}

export function Card({
  className,
  children,
}: {
  className?: string;
  children: React.ReactNode;
}) {
  return (
    <div
      className={cn(
        "rounded-2xl border border-[var(--border)] bg-[var(--surface)] shadow-sm",
        className
      )}
    >
      {children}
    </div>
  );
}

export interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: "primary" | "secondary" | "outline" | "danger" | "ghost";
  size?: "sm" | "md" | "lg";
}

export function Button({
  className,
  variant = "primary",
  size = "md",
  ...props
}: ButtonProps) {
  const variants: Record<NonNullable<ButtonProps["variant"]>, string> = {
    primary:
      "bg-[var(--primary)] text-[var(--primary-fg)] hover:bg-[var(--primary-hover)] shadow-sm",
    secondary:
      "bg-[var(--surface-muted)] text-[var(--text)] hover:opacity-90 border border-[var(--border)]",
    outline:
      "border border-[var(--border)] bg-transparent text-[var(--text)] hover:bg-[var(--surface-muted)]",
    danger: "bg-[var(--danger)] text-white hover:opacity-90",
    ghost: "bg-transparent text-[var(--text)] hover:bg-[var(--surface-muted)]",
  };
  const sizes: Record<NonNullable<ButtonProps["size"]>, string> = {
    sm: "h-9 px-3 text-xs rounded-lg",
    md: "h-11 px-4 text-sm rounded-xl",
    lg: "h-12 px-6 text-base rounded-xl",
  };

  return (
    <button
      className={cn(
        "inline-flex items-center justify-center gap-2 font-semibold transition disabled:opacity-50 disabled:cursor-not-allowed cursor-pointer",
        variants[variant],
        sizes[size],
        className
      )}
      {...props}
    />
  );
}

export function Input({
  className,
  ...props
}: React.InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      className={cn(
        "w-full h-11 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3.5 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:border-[var(--primary)]",
        className
      )}
      {...props}
    />
  );
}

export function Label({
  className,
  ...props
}: React.LabelHTMLAttributes<HTMLLabelElement>) {
  return (
    <label
      className={cn("block text-xs font-semibold tracking-wide text-[var(--text-muted)] mb-1.5", className)}
      {...props}
    />
  );
}

export function Badge({
  tone = "neutral",
  children,
}: {
  tone?: "neutral" | "success" | "warn" | "danger" | "primary";
  children: React.ReactNode;
}) {
  const styles: Record<string, string> = {
    neutral: "bg-[var(--surface-muted)] text-[var(--text-muted)] border-[var(--border)]",
    success: "bg-emerald-500/15 text-[var(--success)] border-emerald-500/30",
    warn: "bg-amber-500/15 text-[var(--warn)] border-amber-500/30",
    danger: "bg-red-500/15 text-[var(--danger)] border-red-500/30",
    primary: "bg-blue-500/15 text-[var(--primary)] border-blue-500/30",
  };
  return (
    <span className={cn("inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-semibold border", styles[tone])}>
      {children}
    </span>
  );
}

export function Skeleton({ className }: { className?: string }) {
  return (
    <div
      aria-hidden="true"
      className={cn("animate-pulse rounded-xl bg-[var(--surface-muted)]", className)}
    />
  );
}

export function Alert({
  tone = "info",
  children,
}: {
  tone?: "info" | "success" | "warn" | "danger";
  children: React.ReactNode;
}) {
  const styles: Record<string, string> = {
    info: "border-blue-500/30 bg-blue-500/10 text-[var(--text)]",
    success: "border-emerald-500/30 bg-emerald-500/10 text-[var(--success)]",
    warn: "border-amber-500/30 bg-amber-500/10 text-[var(--warn)]",
    danger: "border-red-500/30 bg-red-500/10 text-[var(--danger)]",
  };
  return (
    <div role="alert" className={cn("rounded-xl border px-4 py-3 text-sm font-medium", styles[tone])}>
      {children}
    </div>
  );
}
