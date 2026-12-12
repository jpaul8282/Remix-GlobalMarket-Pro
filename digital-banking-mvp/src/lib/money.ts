export function formatMinorUnits(cents: bigint, currency: "EUR" | "USD" | "GBP", locale: "EN" | "NL" = "EN"): string {
  const isNegative = cents < 0n;
  const abs = isNegative ? -cents : cents;
  const major = abs / 100n;
  const minor = abs % 100n;

  const intlLocale = locale === "NL" ? "nl-NL" : "en-US";
  const formattedMajor = new Intl.NumberFormat(intlLocale).format(major);
  const decimalSep = locale === "NL" ? "," : ".";
  const symbol = currency === "EUR" ? "€" : currency === "GBP" ? "£" : "$";
  const sign = isNegative ? "-" : "";

  return `${sign}${symbol}${formattedMajor}${decimalSep}${minor.toString().padStart(2, "0")}`;
}

export function parseMajorToCents(input: string): bigint | null {
  const cleaned = input.trim().replace(",", ".");
  if (!/^\d+(\.\d{1,2})?$/.test(cleaned)) {
    return null;
  }
  const [wholePart = "0", fracPart = ""] = cleaned.split(".");
  const paddedFrac = fracPart.padEnd(2, "0");
  return BigInt(wholePart) * 100n + BigInt(paddedFrac);
}

export function sanitizeCsvCell(value: string): string {
  const str = String(value ?? "");
  const needsPrefix = /^[=+\-@\t\r]/.test(str);
  const safe = needsPrefix ? `'${str}` : str;
  if (/[",\n\r]/.test(safe)) {
    return `"${safe.replace(/"/g, '""')}"`;
  }
  return safe;
}
