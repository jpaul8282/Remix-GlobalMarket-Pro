import { z } from "zod";

export const createTopUpCheckoutSchema = z.object({
  accountId: z.string().trim().min(1, "Target account is required"),
  amountCents: z
    .union([
      z.number().int().min(100).max(5_000_000),
      z.string().regex(/^\d+$/, "Amount in cents must be an integer"),
    ])
    .transform((val) => BigInt(val))
    .refine(
      (val) => val >= 100n && val <= 5_000_000n,
      "Top-up must be between 1.00 and 50,000.00 in minor units"
    ),
  paymentMethod: z.enum(["card", "ideal", "sepa_debit"]),
  idempotencyKey: z.string().trim().min(8).max(128),
});
