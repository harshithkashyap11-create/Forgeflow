// Run in a fresh Playwright CLI session pointed at the fictional demo.
async (page) => {
  async function signIn() {
    await page.getByLabel("Username").fill("inventory");
    await page.getByLabel("Password").fill("forgeflow-demo");
    await page.getByRole("button", { name: "Sign in", exact: true }).click();
    await page.getByRole("heading", { name: "Receive material" }).waitFor();
  }

  await signIn();
  const url = "**/api/v1/factory/stock";
  let originalPayload;
  let originalOutcome;
  await page.route(url, async (route) => {
    originalPayload = route.request().postDataJSON();
    const response = await route.fetch();
    if (response.status() !== 201) throw new Error(`Expected original receipt to commit, got ${response.status()}`);
    originalOutcome = await response.json();
    await route.abort("connectionreset");
  }, { times: 1 });
  const lot = `REPLAY-${Date.now()}`;
  await page.getByLabel("Supplier lot reference").fill(lot);
  await page.getByRole("button", { name: "Receive stock" }).click();
  await page.getByRole("button", { name: "Retry pending receipt" }).waitFor();
  await page.waitForFunction(() => !document.querySelector("button.btn.secondary-btn:disabled"));
  if (!originalOutcome || !originalPayload.receiptReference) throw new Error("The first receipt did not reach the server");

  await page.reload();
  await page.getByRole("button", { name: "Retry pending receipt" }).waitFor();
  let replayPayload;
  await page.route(url, async (route) => {
    replayPayload = route.request().postDataJSON();
    await route.continue();
  }, { times: 1 });
  const retry = page.waitForResponse((response) => response.url().endsWith("/api/v1/factory/stock"));
  await page.getByRole("button", { name: "Retry pending receipt" }).click();
  const response = await retry;
  const replayOutcome = await response.json();
  if (response.status() !== 201 || replayOutcome.firstStockId !== originalOutcome.firstStockId ||
      JSON.stringify(replayPayload) !== JSON.stringify(originalPayload)) {
    throw new Error("Reload changed the operation identity, payload, or resulting stock");
  }
  await page.getByText("Material received.", { exact: true }).waitFor();
  const lotUnits = await page.getByText(`Lot ${lot}`, { exact: false }).count();
  if (lotUnits !== 2) throw new Error(`Expected exactly two stock units for the lot, found ${lotUnits}`);
  await page.getByRole("button", { name: "Receive stock" }).waitFor();
  return { lot, firstStockId: replayOutcome.firstStockId, lotUnits };
}
