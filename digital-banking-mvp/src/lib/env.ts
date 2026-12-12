import crypto from "crypto";

const globalForSecrets = globalThis as unknown as {
  __ephemeralSessionSecret?: Buffer;
  __ephemeralTotpKey?: Buffer;
};

function deriveKey32(raw: string | undefined, fallbackKey: "__ephemeralSessionSecret" | "__ephemeralTotpKey"): Buffer {
  const trimmed = raw?.trim();
  if (trimmed && trimmed.length >= 16) {
    return crypto.createHash("sha256").update(trimmed, "utf8").digest();
  }
  if (!globalForSecrets[fallbackKey]) {
    globalForSecrets[fallbackKey] = crypto.randomBytes(32);
  }
  return globalForSecrets[fallbackKey];
}

export function getSessionSecret(): Buffer {
  return deriveKey32(process.env.SESSION_SIGNING_SECRET, "__ephemeralSessionSecret");
}

export function getTotpEncryptionKey(): Buffer {
  return deriveKey32(process.env.TOTP_ENCRYPTION_KEY, "__ephemeralTotpKey");
}

export function getAllowedOrigins(): string[] {
  const raw = process.env.ALLOWED_ORIGINS || process.env.APP_ORIGIN || "http://localhost:3000";
  return raw
    .split(",")
    .map((origin) => origin.trim())
    .filter(Boolean);
}

export function isProduction(): boolean {
  return process.env.NODE_ENV === "production";
}
