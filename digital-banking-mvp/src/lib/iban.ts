import crypto from "crypto";

const IBAN_LENGTHS: Record<string, number> = {
  NL: 18,
  DE: 22,
  BE: 16,
  FR: 27,
  GB: 22,
  ES: 24,
  IT: 27,
  LU: 20,
};

export function normalizeIban(rawIban: string): string {
  return rawIban.replace(/\s+/g, "").toUpperCase();
}

export function computeIbanMod97(iban: string): number {
  const normalized = normalizeIban(iban);
  const rearranged = normalized.slice(4) + normalized.slice(0, 4);

  let remainder = 0;
  for (const ch of rearranged) {
    const expanded = ch >= "A" && ch <= "Z" ? (ch.charCodeAt(0) - 55).toString() : ch;
    for (const digit of expanded) {
      remainder = (remainder * 10 + Number(digit)) % 97;
    }
  }
  return remainder;
}

export function isValidIban(rawIban: string): boolean {
  const iban = normalizeIban(rawIban);
  if (!/^[A-Z]{2}\d{2}[A-Z0-9]{10,30}$/.test(iban)) {
    return false;
  }
  const country = iban.slice(0, 2);
  const expectedLength = IBAN_LENGTHS[country];
  if (expectedLength && iban.length !== expectedLength) {
    return false;
  }
  return computeIbanMod97(iban) === 1;
}

export function generateDemoDutchIban(bankCode = "NVBK"): string {
  const accountDigits = crypto.randomInt(1_000_000_000, 9_999_999_999).toString();
  const placeholder = `NL00${bankCode}${accountDigits}`;
  const mod = computeIbanMod97(placeholder);
  const checkDigits = (98 - mod).toString().padStart(2, "0");
  return `NL${checkDigits}${bankCode}${accountDigits}`;
}

export function formatIbanDisplay(rawIban: string): string {
  const clean = normalizeIban(rawIban);
  return clean.replace(/(.{4})/g, "$1 ").trim();
}
