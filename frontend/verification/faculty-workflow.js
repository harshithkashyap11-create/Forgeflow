async (page) => {
  const fill = async (scope, fields) => {
    for (const [name, value] of Object.entries(fields)) await scope.getByLabel(name, {exact:true}).fill(value);
  };
  const button = (scope, name) => scope.getByRole("button", {name, exact:true});
  const panel = (name, level = "h2") => page.locator("section.factory-panel").filter({has: page.locator(level).filter({hasText:name})}).first();
  const go = async (name) => { await button(page,name).click(); };
  const text = async (match) => page.getByText(match,{exact:typeof match === "string"}).first().waitFor();
  const signIn = async (user) => {
    await fill(page, {Username:user, Password:"forgeflow-demo"});
    await go("Sign in");
    await button(page,"Production").waitFor();
  };
  const date = "2036-01-07";
  const fixture = new URL(page.url()).searchParams;
  const withReplacement = fixture.has("replacement");
  const withLifecycle = fixture.has("lifecycle");
  await page.getByRole("button",{name:/Open demo as manager/}).click();
  await go("Factory setup");
  await fill(page, {"Factory name":"Apex Aluminium Works",Address:"10 Fictional Lane","Hourly machine rate":"360"});
  await go("Save factory profile");
  await text("Factory setup saved.");
  await page.locator("select").filter({has:page.locator("option[value=skills]")}).selectOption("skills");
  await page.getByLabel("Catalog name",{exact:true}).fill("ASSEMBLY");
  await go("Add catalog entry");
  await text("Factory setup saved.");
  await page.getByLabel("Catalog name",{exact:true}).fill("NESTING");
  await go("Add catalog entry");
  await text("Factory setup saved.");
  await go("Edit Ravi");
  await page.getByRole("group",{name:"Additional qualifications"}).getByLabel("ASSEMBLY",{exact:true}).check();
  await go("Save employee");
  await text("Resource updated.");
  await page.locator("#machine-name").fill("Fixture Assembly Bench");
  await page.locator("#machine-skill").selectOption("NESTING");
  await page.getByRole("group",{name:"Additional machine capabilities"}).getByLabel("ASSEMBLY",{exact:true}).check();
  await go("Add machine");
  await text(/Fixture Assembly Bench · NESTING, ASSEMBLY/);
  await go("Factory journey");
  await go("Products");
  await fill(page, {"Product code":"F-FRAME","Product name":"Apex frame","Component code":"SIDE","Material code":"AL-30",
    Grade:"6063",Profile:"30 MM TUBE","Length (mm)":"900","Pieces per product":"2","Estimated material cost per metre":"100",
    "Operation code":"CUT","Required skill":"CUTTING","Minutes per product":"8"});
  await go("Add operation");
  const assembly=page.getByRole("group",{name:"Operation 2"});
  await fill(assembly,{"Operation code":"ASSEMBLE","Required skill":"ASSEMBLY","Minutes per product":"5",
    "Predecessor codes, separated by commas":"CUT"});
  await go("Publish revision");
  await text("Product revision published.");
  await go("Orders");
  await page.getByLabel("Enquiry type").selectOption("product");
  await fill(page,{Customer:"Fictional Frame Buyer","Product quantity":"2","Requested delivery date":"2036-01-19"});
  await go("Create product enquiry");
  await fill(page,{"Selling price":"5000","Valid through":"2036-01-15"});
  await go("Calculate quotation");
  await go("Approve product quotation");
  await go("Record customer acceptance");
  await text(/Quote 1 · accepted/);
  await fill(page,{Customer:"Fictional Annex Buyer","Product quantity":"1","Requested delivery date":"2036-01-19"});
  await go("Create product enquiry");
  const second = panel(/Fictional Annex Buyer/);
  await fill(second,{"Selling price":"3000","Valid through":"2036-01-15"});
  await button(second,"Calculate quotation").click();
  await button(second,"Approve product quotation").click();
  await button(second,"Record customer acceptance").click();
  await second.getByText(/Quote 1 · accepted/).waitFor();

  await go("Procurement");
  await fill(page,{"Supplier name":"Example Aluminium","Contact name":"Fictional Clerk","Contact details":"orders@example.invalid"});
  await go("Add supplier");
  await fill(page,{"Material code":"AL-30",Grade:"6063",Profile:"30 MM TUBE","Supplier stock length (mm)":"6000","Cost per stock unit":"600"});
  await go("Add supplier specification");
  await page.getByLabel("Product enquiry or order",{exact:true}).selectOption("1");
  await go("Check compatible stock");
  await text("Current compatible stock did not pass the packing check. Suggested replenishment follows.");
  await text(/AL-30 · 6063 · 30 MM TUBE · 1 × 6000 mm · Verified sufficient/);
  await fill(page,{"Units":"2","Expected delivery date":"2036-01-06"});
  await go("Request purchase");
  await go("Approve purchase");
  await fill(page,{"Supplier purchase reference":"PO-BROWSER"});
  await go("Place purchase order");
  await go("Sign out");
  await signIn("inventory");
  await go("Procurement");
  await fill(page,{"Supplier lot reference":"LOT-BROWSER","Accepted units":"2","Rejected units":"0","Inspection notes":"Matched grade and profile","Stock location":"Rack A"});
  await go("Record inspected delivery");
  await text("Delivery recorded.");
  await text(/2 of 2 accepted/);

  await go("Sign out");
  await signIn("manager");
  await go("Procurement");
  await page.getByLabel("Product enquiry or order",{exact:true}).selectOption("1");
  await go("Check compatible stock");
  await text("Unreserved compatible stock can satisfy this order.");
  await go("Order selection");
  await page.getByLabel(/Fictional Frame Buyer/).check();
  await page.getByLabel(/Fictional Annex Buyer/).check();
  await fill(page,{"Planning window starts":"2036-01-07T09:00","Planning window ends":"2036-01-07T18:00"});
  await go("Assess orders");
  await text(/Feasible in assessed window/);
  await page.getByText("Proposed stock and cuts",{exact:true}).click();
  await text(/Stock #\d+ · Order #1 SIDE, 4 × 900 mm · Order #2 SIDE, 2 × 900 mm/);
  await go("Confirm and publish production");
  await text("Selected orders confirmed and production schedule published.");
  await go("Production");
  const outage=panel(/Resource disruptions/);
  await outage.getByLabel("Resource type",{exact:true}).selectOption("MACHINE");
  await fill(outage,{"Resource ID":"1",Reason:"Fictional saw outage"});
  await button(outage,"Save disruption update").click();
  await text("Resource disruption updated.");
  const repair=panel(/Propose a schedule repair/);
  await repair.getByLabel("Disruption",{exact:true}).selectOption("MACHINE");
  await fill(repair,{"Employee, machine, order or assignment ID":"1","Window start (factory time)":"2036-01-07T09:00",
    "Window end (factory time)":"2036-01-07T18:00","Reason or scenario assumption":"Fictional saw outage"});
  await button(repair,"Preview repair").click();
  await button(repair,"Approve reviewed repair").click();
  await text("Repair approved and committed.");
  await go("Orders");
  await fill(page,{"Criterion name":"Frame dimensions","Inspection instruction":"Check each side and corner"});
  await go("Add inspection criterion");
  await text("Inspection criterion saved.");

  const clockSession = await page.context().browser().newContext();
  const api = new URL("/api/v1",page.url()).href;
  const csrf = await (await clockSession.request.get(`${api}/session/csrf`)).json();
  const clockLogin = await clockSession.request.post(`${api}/session/login`,{
    headers:{"X-CSRF-TOKEN":csrf.csrfToken},form:{username:"manager",password:"forgeflow-demo"},
  });
  if (!clockLogin.ok()) throw new Error("Could not start the demo clock session.");
  const manager = await (await clockSession.request.get(`${api}/session`)).json();
  const advanceTo = async (code) => {
    const workspace = await (await clockSession.request.get(`${api}/factory`)).json();
    const job = workspace.jobs.find((entry) => entry.workOrder === code && entry.status === "ASSIGNED");
    const response = await clockSession.request.post(`${api}/demo/clock`, {
      headers:{"X-CSRF-TOKEN":manager.csrfToken},data:{factoryTime:job.scheduledStart},
    });
    if (!response.ok()) throw new Error("Start the packaged demo with --forgeflow.demo.clock-control=true.");
  };
  await go("Sign out");
  await signIn("worker");
  await go("Production");
  const production = (code, operation) => page.locator("section.factory-panel")
    .filter({has:page.getByRole("heading",{name:new RegExp(code + " · Assignment")})})
    .filter({hasText:new RegExp("Routed operation " + operation),hasNotText:/replaced · Employee/});
  const cutting = production("RO-1-1", "CUT");
  const secondCutting = production("RO-1-2", "CUT");
  const assemblyJob = production("RO-1-3", "ASSEMBLE");
  await button(cutting,"Start work").click();
  await text(/cannot begin before its scheduled start/);
  await advanceTo("RO-1-1");
  await button(cutting,"Start work").click();
  await button(cutting,"Show batch material and measurements").click();
  await fill(cutting,{"Order #1 SIDE quantity":withReplacement ? "3" : "4","Order #1 SIDE measured length (mm)":"900",
    "Order #2 SIDE quantity":"2","Order #2 SIDE measured length (mm)":"900",
    "Reusable length (mm)":withReplacement ? "632" : "582","Scrap length (mm)":"0","Cutting losses (mm)":"18"});
  if (withReplacement) {
    const disposition = cutting.locator("details").filter({hasText:"Record rejected SIDE for order #1"});
    await disposition.locator("summary").click();
    await fill(disposition,{"Rejected quantity":"1","Rejected piece length (mm)":"850","Reason for rejected output":"Measured short"});
  }
  await button(cutting,"Save bar measurements").click();
  await text("Measured output recorded.");
  if (withReplacement) {
    await text(/1 rejected at 850 mm/);
    await go("Sign out");
    await signIn("manager");
    await go("Production");
    await button(cutting,"Show batch material and measurements").click();
    await button(cutting,"Review replacement stock").click();
    await fill(cutting,{"Replacement reason":"Replace the short side"});
    await button(cutting,"Reserve reviewed replacement stock").click();
    await text("Replacement stock reserved.");
    await go("Sign out");
    await signIn("worker");
    await go("Production");
    await button(cutting,"Show batch material and measurements").click();
    await fill(cutting,{"Order #1 SIDE quantity":"1","Order #1 SIDE measured length (mm)":"900",
      "Reusable length (mm)":"5097","Scrap length (mm)":"0","Cutting losses (mm)":"3"});
    await button(cutting,"Save bar measurements").click();
    await text("Measured output recorded.");
  }
  await page.waitForTimeout(1100);
  await button(cutting,"Complete work").click();
  await button(assemblyJob,"Start work").click();
  await text(/Complete the predecessor operations/);
  await go("Sign out");
  await signIn("supervisor");
  await go("Production");
  await advanceTo("RO-1-2");
  await button(secondCutting,"Start work").click();
  await button(secondCutting,"Complete work").click();
  await go("Sign out");
  await signIn("worker");
  await go("Production");
  await advanceTo("RO-1-3");
  await button(assemblyJob,"Start work").click();
  await button(assemblyJob,"Show progress and issues").click();
  await fill(assemblyJob,{"Cumulative completed units":"2"});
  await button(assemblyJob,"Record progress").click();
  await text("Progress recorded.");
  await button(assemblyJob,"Complete work").click();
  await text("Production status updated.");
  await clockSession.close();

  await go("Sign out");
  await signIn("supervisor");
  await go("Orders");
  await button(panel(/Fictional Frame Buyer/),"Show inspection and shipments").click();
  await fill(page,{"Accepted quantity":"1","Rejected quantity":"0","Rework quantity":"1",
    "Defect reason":"Corner fitting","Inspection notes":"One unit passed"});
  await go("Record inspection quantities");
  await text("Inspection recorded.");
  await text("rework pending");
  await fill(page,{"Reworked units":"1","Rework notes":"Aligned the corner"});
  await go("Record rework completion");
  await text("Rework completed. Units are ready for re-inspection.");
  await text("ready for reinspection");
  await fill(page,{"Accepted quantity":"1","Rejected quantity":"0","Rework quantity":"0","Inspection notes":"Reworked unit passed"});
  await go("Record inspection quantities");
  await text(/2 accepted · 0 rejected/);

  await go("Sign out");
  await signIn("dispatch");
  await go("Orders");
  await button(panel(/Fictional Frame Buyer/),"Show inspection and shipments").click();
  await fill(page,{"Shipment reference":"SHIP-BROWSER","Quantity to reserve":"1"});
  await go("Reserve shipment");
  await go("Release shipment");
  await fill(page,{"Actual delivery date":date});
  await go("Confirm delivery");
  await text("Delivery confirmed.");

  await go("Sign out");
  await signIn("manager");
  await go("Orders");
  await button(panel(/Fictional Frame Buyer/),"Show invoices and receivables").click();
  await fill(page,{"Invoice reference":"INV-BROWSER","Invoice quantity":"1"});
  await go("Issue invoice");
  await fill(page,{"Payment reference":"PAY-BROWSER","Payment amount":"750","Payment date":date});
  await go("Record invoice payment");
  await text(/INV-BROWSER.*1,750.00 outstanding/);
  const order = panel(/Fictional Frame Buyer/);
  await button(order,"Show cost summary").click();
  await order.getByRole("row",{name:/^Material /}).getByRole("cell",{name:withReplacement ? /446.49/ : /361.20/}).waitFor();
  for (const component of ["Labour","Machine"])
    await order.getByRole("row",{name:new RegExp("^" + component + " ")}).getByRole("cell").nth(1).getByText(/₹[0-9,.]*[1-9]/).waitFor();
  await order.getByText(/Allocated to 1 delivered units/).waitFor();
  if (withLifecycle) {
    await button(order,"Show inspection and shipments").click();
    await fill(order,{"Shipment reference":"SHIP-BROWSER-FINAL","Quantity to reserve":"1"});
    await button(order,"Reserve shipment").click();
    await button(order,"Release shipment").click();
    await fill(order,{"Actual delivery date":date});
    await button(order,"Confirm delivery").click();
    await text("Delivery confirmed.");
    await button(order,"Show invoices and receivables").click();
    await fill(order,{"Invoice reference":"INV-BROWSER-FINAL","Invoice quantity":"1"});
    await button(order,"Issue invoice").click();
    const firstInvoice = order.locator("li").filter({hasText:/^INV-BROWSER · /});
    const finalInvoice = order.locator("li").filter({hasText:/^INV-BROWSER-FINAL · /});
    await fill(firstInvoice,{"Payment reference":"PAY-BROWSER-BALANCE","Payment amount":"1750","Payment date":date});
    await button(firstInvoice,"Record invoice payment").click();
    await fill(finalInvoice,{"Payment reference":"PAY-BROWSER-FINAL","Payment amount":"2500","Payment date":date});
    await button(finalInvoice,"Record invoice payment").click();
    await text(/INV-BROWSER-FINAL.*0.00 outstanding/);
    await button(order,"Review order impact").click();
    await fill(order,{"Order closure reason":"Delivered in full and settled"});
    await button(order,"Close order").click();
    await text("Order closed.");
  }
  await go("Sign out");
  await signIn("executive");

  await go("Executive");
  await fill(page,{"Period starts":date,"Period ends":date});
  await go("Show period results");
  await text("Invoiced revenue");
  await text("Operating profit");
  await page.getByText("Order contribution",{exact:true}).locator("xpath=following-sibling::dd[1]").getByText(/₹/).waitFor();
  await page.getByText("Invoiced orders",{exact:true}).click();
  await text(new RegExp("Order #1 · " + (withLifecycle ? "2" : "1") + " units ·.*contribution"));
  await go("Sandbox");
  await page.getByLabel("Include a hypothetical order",{exact:true}).check();
  await fill(page,{"Scenario name":"Second order scenario","Planning start":"2036-01-08T09:00","Planning end":"2036-01-08T18:00",
    "Hypothetical quantity":"1","Hypothetical due date":"2036-01-19","Hypothetical selling price":"3500"});
  await go("Run and save scenario");
  await page.getByRole("heading",{name:"Second order scenario",exact:true}).waitFor();
  await text(/Best verified candidate/);
  await page.getByText(/^Candidate 1 · .* · Feasible$/).click();
  await text(/packed stock cost.*estimated direct cost.*estimated contribution/);
  await page.getByRole("button",{name:/Second order scenario · Planning version/}).click();
  await go("Replay captured inputs");
  await text("Recomputed results match the saved decision.");
  if (withLifecycle) {
    await go("Sign out");
    await signIn("manager");
    await go("Orders");
    await page.getByLabel("Enquiry type").selectOption("cutting");
    await fill(page,{Customer:"Cancelled before release","Material code":"AL-30","Piece length (mm)":"400","Quantity":"1"});
    await go("Create enquiry");
    const cancelled = panel(/Cancelled before release/);
    await button(cancelled,"Review order impact").click();
    await fill(cancelled,{"Order cancellation reason":"Customer withdrew before scheduling"});
    await button(cancelled,"Cancel order").click();
    await text("Order cancelled and eligible commitments released.");
  }
  return { sharedCuttingBar:true, earlyAssemblyBlocked:true, factory:"Apex Aluminium Works", shipment:"SHIP-BROWSER", invoice:"INV-BROWSER", allocated:750, outstanding:withLifecycle ? 0 : 1750, scenario:"Second order scenario" };
}
