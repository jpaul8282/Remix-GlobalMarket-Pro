import { EntryDirection } from "@prisma/client";
import { describe, expect, it } from "vitest";
import { generateDemoDutchIban, isValidIban, normalizeIban } from "@/lib/iban";
import {
  evaluateTransactionFlags,
  HIGH_AMOUNT_FLAG_CENTS,
  STEP_UP_THRESHOLD_CENTS,
  validateBalancedEntries,
} from "@/lib/ledger";
import { formatMinorUnits, parseMajorToCents, sanitizeCsvCell } from "@/lib/money";
import { generateBase32Secret, generateTotpCode, verifyTotpCode } from "@/lib/totp";

describe("Double-entry ledger & transfer logic", () => {
  it("accepts balanced debit/credit pairs in integer minor units", () => {
    const res = validateBalancedEntries([
      { accountId: "acc_src", direction: EntryDirection.DEBIT, amountCents: 12550n },
      { accountId: "acc_dst", direction: EntryDirection.CREDIT, amountCents: 12550n },
    ]);
    expect(res.balanced).toBe(true);
    expect(res.totalDebits).toBe(12550n);
    expect(res.totalCredits).toBe(12550n);
  });

  it("rejects unbalanced, single-leg, or zero-amount ledger entries", () => {
    expect(
      validateBalancedEntries([
        { accountId: "acc_src", direction: EntryDirection.DEBIT, amountCents: 1000n },
        { accountId: "acc_dst", direction: EntryDirection.CREDIT, amountCents: 999n },
      ]).balanced
    ).toBe(false);

    expect(
      validateBalancedEntries([
        { accountId: "acc_src", direction: EntryDirection.DEBIT, amountCents: 1000n },
      ]).balanced
    ).toBe(false);

    expect(
      validateBalancedEntries([
        { accountId: "acc_src", direction: EntryDirection.DEBIT, amountCents: 0n },
        { accountId: "acc_dst", direction: EntryDirection.CREDIT, amountCents: 0n },
      ]).balanced
    ).toBe(false);
  });

  it("flags transfers > €5,000 and > 5 transfers within 10 minutes", () => {
    expect(STEP_UP_THRESHOLD_CENTS).toBe(50_000n);
    expect(HIGH_AMOUNT_FLAG_CENTS).toBe(500_000n);

    expect(evaluateTransactionFlags(500_000n, 4)).toEqual({
      flaggedForReview: false,
      flagReason: null,
    });

    expect(evaluateTransactionFlags(500_001n, 0)).toEqual({
      flaggedForReview: true,
      flagReason: "AMOUNT_OVER_5000_EUR",
    });

    expect(evaluateTransactionFlags(10_000n, 5)).toEqual({
      flaggedForReview: true,
      flagReason: "VELOCITY_OVER_5_IN_10M",
    });

    expect(evaluateTransactionFlags(600_000n, 6)).toEqual({
      flaggedForReview: true,
      flagReason: "AMOUNT_OVER_5000_EUR,VELOCITY_OVER_5_IN_10M",
    });
  });
});

describe("IBAN MOD-97 validation & integer cent formatting", () => {
  it("generates and validates MOD-97 NL IBANs and rejects tampered check digits", () => {
    const iban = generateDemoDutchIban("NVBK");
    expect(isValidIban(iban)).toBe(true);
    expect(isValidIban(`nl ${iban.slice(2)}`)).toBe(true);

    const badCheck = iban.slice(0, 2) === "NL" ? `NL00${iban.slice(4)}` : iban;
    if (badCheck !== iban) {
      expect(isValidIban(badCheck)).toBe(false);
    }
    expect(normalizeIban("nl48 nvbk 1234 5678 90")).toBe("NL48NVBK1234567890");
  });

  it("parses and formats integer minor units without floats and neutralizes CSV injection", () => {
    expect(parseMajorToCents("123.45")).toBe(12345n);
    expect(parseMajorToCents("123,4")).toBe(12340n);
    expect(parseMajorToCents("12.345")).toBeNull();

    expect(formatMinorUnits(12345n, "EUR", "EN")).toBe("€123.45");
    expect(formatMinorUnits(12345n, "EUR", "NL")).toBe("€123,45");

    expect(sanitizeCsvCell("=CMD|' /C calc'!A0")).toBe("'=CMD|' /C calc'!A0");
    expect(sanitizeCsvCell("+100")).toBe("'+100");
    expect(sanitizeCsvCell("Normal reference")).toBe("Normal reference");
  });
});

describe("RFC 6238 TOTP 2FA", () => {
  it("verifies valid 6-digit TOTP codes and rejects incorrect ones", () => {
    const secret = generateBase32Secret(20);
    const now = 1_760_000_000_000;
    const validCode = generateTotpCode(secret, now);

    expect(validCode).toMatch(/^\d{6}$/);
    expect(verifyTotpCode(secret, validCode, now)).toBe(true);
    expect(verifyTotpCode(secret, "000000", now + 600_000)).toBe(false);
  });
});
