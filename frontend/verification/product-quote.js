async (page) => {
  await page.getByRole("button", { name: "Open demo as manager" }).click();
  await page.getByRole("button", { name: "Products", exact: true }).click();
  const values = {
    "Product code":"APEX-FRAME", "Product name":"Apex frame", "Component code":"SIDE",
    "Material code":"AL-30", "Grade":"6063", "Profile":"30 MM TUBE", "Length (mm)":"1200",
    "Pieces per product":"2", "Estimated material cost per metre":"100", "Operation code":"CUT",
    "Required skill":"CUTTING", "Minutes per product":"8"
  };
  for (const [label, value] of Object.entries(values)) await page.getByLabel(label, { exact: true }).fill(value);
  await page.getByRole("button", { name: "Publish revision" }).click();
  await page.getByText("Product revision published.", { exact: true }).waitFor();
  await page.getByRole("button", { name: "Orders", exact: true }).click();
  await page.getByLabel("Enquiry type").selectOption("product");
  await page.getByLabel("Customer").fill("Fictional Frame Buyer");
  await page.getByLabel("Product quantity").fill("2");
  await page.getByLabel("Requested delivery date").fill("2036-01-19");
  await page.getByRole("button", { name: "Create product enquiry" }).click();
  await page.getByLabel("Selling price", { exact: true }).fill("5000");
  await page.getByLabel("Valid through").fill("2036-01-05");
  await page.getByRole("button", { name: "Calculate quotation" }).click();
  await page.getByRole("button", { name: "Approve product quotation" }).click();
  await page.getByRole("button", { name: "Record customer acceptance" }).click();
  await page.getByText(/Quote 1 · accepted/).waitFor();
  return await page.getByText(/Quote 1 · accepted/).textContent();
}
