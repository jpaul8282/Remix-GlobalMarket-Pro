import { expect, test } from "@playwright/test";
import Stripe from "stripe";

test("register -> Stripe test webhook top-up -> IBAN transfer -> CSV export", async ({ page }) => {
  const uniqueSuffix = `${Date.now()}_${Math.floor(Math.random() * 10000)}`;
  const email = `e2e_${uniqueSuffix}@novabank.demo`;
  const password = "DemoPassword123";

  // 1. Register a fresh user
  await page.goto("/");
  await page.getByTestId("tab-register").click();
  await page.getByTestId("register-fullname").fill("E2E Tester");
  await page.getByTestId("auth-email").fill(email);
  await page.getByTestId("auth-password").fill(password);
  await page.getByTestId("auth-submit").click();

  await expect(page).toHaveURL(/\/dashboard/);
  await expect(page.getByTestId("balance-EUR")).toContainText("€0.00");

  // Fetch user & EUR account ID via authenticated API inside browser context
  const meAccounts = await page.evaluate(async () => {
    const [meRes, accRes] = await Promise.all([
      fetch("/api/auth/me", { credentials: "same-origin" }).then((r) => r.json()),
      fetch("/api/accounts", { credentials: "same-origin" }).then((r) => r.json()),
    ]);
    return { user: meRes.user, eurAccount: accRes.accounts.find((a: { currency: string }) => a.currency === "EUR") };
  });

  expect(meAccounts.user?.id).toBeTruthy();
  expect(meAccounts.eurAccount?.id).toBeTruthy();

  // 2. Simulate verified Stripe Test Mode webhook delivery (checkout.session.completed)
  const webhookSecret = process.env.STRIPE_WEBHOOK_SECRET || "whsec_test_ci_secret_only";
  const stripe = new Stripe(process.env.STRIPE_SECRET_KEY || "sk_test_placeholder_for_signing");
  const payload = JSON.stringify({
    id: `evt_e2e_${uniqueSuffix}`,
    object: "event",
    type: "checkout.session.completed",
    data: {
      object: {
        id: `cs_test_${uniqueSuffix}`,
        payment_status: "paid",
        payment_intent: `pi_test_${uniqueSuffix}`,
        payment_method_types: ["ideal"],
        metadata: {
          userId: meAccounts.user.id,
          accountId: meAccounts.eurAccount.id,
          currency: "EUR",
          amountCents: "25000", // €250.00
          paymentMethod: "ideal",
          idempotencyKey: `e2e_topup_${uniqueSuffix}`,
        },
      },
    },
  });

  const sig = stripe.webhooks.generateTestHeaderString({
    payload,
    secret: webhookSecret,
  });

  const webhookRes = await page.request.post("/api/webhooks/stripe", {
    headers: {
      "stripe-signature": sig,
      "content-type": "application/json",
    },
    data: payload,
  });
  expect(webhookRes.status()).toBe(200);

  await page.reload();
  await expect(page.getByTestId("balance-EUR")).toContainText("€250.00");

  // 3. Transfer €50.00 to seeded demo customer Alice van Dijk via mandatory review screen
  const aliceIban = (() => {
    const base = "NL00NVBK1000000001";
    const rearranged = base.slice(4) + base.slice(0, 4);
    let rem = 0;
    for (const ch of rearranged) {
      const exp = ch >= "A" && ch <= "Z" ? (ch.charCodeAt(0) - 55).toString() : ch;
      for (const d of exp) rem = (rem * 10 + Number(d)) % 97;
    }
    const check = (98 - rem).toString().padStart(2, "0");
    return `NL${check}NVBK1000000001`; // NL34NVBK1000000001
  })();
  await page.getByTestId("nav-tab-transfer").click();
  await page.getByTestId("transfer-recipient-iban").fill(aliceIban);
  await page.getByTestId("transfer-amount").fill("50.00");
  await page.getByTestId("transfer-reference").fill("Playwright E2E Payment");
  await page.getByTestId("transfer-review-btn").click();

  await expect(page.getByTestId("transfer-review-screen")).toBeVisible();
  await expect(page.getByTestId("review-amount-display")).toContainText("€50.00");
  await page.getByTestId("transfer-confirm-btn").click();

  // Verify updated balance (€250.00 - €50.00 = €200.00)
  await page.getByTestId("nav-tab-overview").click();
  await expect(page.getByTestId("balance-EUR")).toContainText("€200.00");

  // 4. Export CSV from Transaction History
  await page.getByTestId("nav-tab-history").click();
  await expect(page.getByTestId("history-row").first()).toBeVisible();

  const downloadPromise = page.waitForEvent("download");
  await page.getByTestId("export-csv-link").click();
  const download = await downloadPromise;
  expect(download.suggestedFilename()).toMatch(/novabank-transactions-.*\.csv$/);
});
