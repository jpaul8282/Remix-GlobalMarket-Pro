import { z } from "zod";

export const registerSchema = z.object({
  email: z.string().trim().email("Valid email is required").max(254),
  password: z
    .string()
    .min(10, "Password must be at least 10 characters")
    .max(128)
    .regex(/[A-Z]/, "Password must contain an uppercase letter")
    .regex(/[a-z]/, "Password must contain a lowercase letter")
    .regex(/[0-9]/, "Password must contain a number"),
  fullName: z.string().trim().min(2, "Full name is required").max(120),
  preferredLocale: z.enum(["EN", "NL"]).optional().default("EN"),
});

export const loginSchema = z.object({
  email: z.string().trim().email().max(254),
  password: z.string().min(1).max(128),
  totpCode: z
    .string()
    .trim()
    .regex(/^\d{6}$/, "TOTP code must be 6 digits")
    .optional(),
});

export const verifyTotpSchema = z.object({
  code: z
    .string()
    .trim()
    .regex(/^\d{6}$/, "Verification code must be 6 digits"),
  mode: z.enum(["enable", "step_up"]).optional().default("enable"),
});
