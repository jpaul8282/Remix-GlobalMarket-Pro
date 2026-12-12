import { z } from "zod";
import { isValidIban, normalizeIban } from "@/lib/iban";

const amountCentsSchema = z
  .union([
    z.number().int().positive().max(10_000_000_00),
    z.string().regex(/^\d+$/, "Amount in cents must be a positive integer"),
  ])
  .transform((val) => BigInt(val))
  .refine((val) => val > 0n && val <= 10_000_000_00n, {
    message: "Amount must be between 1 cent and €10,000,000.00",
  });

export const createSubAccountSchema = z.object({
  currency: z.enum(["USD", "GBP"]),
});

export const transferReviewSchema = z.object({
  fromAccountId: z.string().trim().min(1, "Source account is required"),
  recipientIban: z
    .string()
    .trim()
    .transform(normalizeIban)
    .refine(isValidIban, "Invalid IBAN check digits or format"),
  amountCents: amountCentsSchema,
  reference: z.string().trim().max(140).optional().default(""),
});

export const transferExecuteSchema = transferReviewSchema.extend({
  idempotencyKey: z.string().trim().min(8, "Idempotency key required").max(128),
  stepUpTotpCode: z
    .string()
    .trim()
    .regex(/^\d{6}$/, "Step-up 2FA code must be 6 digits")
    .optional(),
});

export const virtualCardPatchSchema = z.object({
  cardId: z.string().trim().min(1),
  isFrozen: z.boolean().optional(),
  monthlyLimitCents: z
    .union([z.number().int().min(0).max(5_000_000_00), z.string().regex(/^\d+$/)])
    .transform((val) => BigInt(val))
    .refine((val) => val >= 0n && val <= 5_000_000_00n, "Invalid monthly limit")
    .optional(),
});

export const preferencesPatchSchema = z.object({
  preferredLocale: z.enum(["NL", "EN"]),
});
