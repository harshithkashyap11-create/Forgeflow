import React, { useEffect, useId, useState } from "react";
import ProductCatalogue from "./ProductCatalogue.jsx";
import OrderSelection from "./OrderSelection.jsx";
import Procurement from "./Procurement.jsx";
import OrderLifecycle from "./OrderLifecycle.jsx";
import FulfilmentPanel from "./FulfilmentPanel.jsx";
import RoutedMaterial from "./RoutedMaterial.jsx";
import BillingPanel from "./BillingPanel.jsx";
import Sandbox from "./Sandbox.jsx";
import ShopFloorReport from "./ShopFloorReport.jsx";
import Executive from "./Executive.jsx";

export function Field({ label, name, type = "text", value, options, optional, ...input }) {
  const id = useId();
  return <div className="field factory-field">
    <label htmlFor={id}>{label}</label>
    {options ? <select id={id} className="form-select" name={name} defaultValue={value} required={!optional}>
      {options.map(([id, text]) => <option key={id} value={id}>{text}</option>)}
    </select> : <input id={id} className="form-control" name={name} type={type} defaultValue={value}
      required={!optional} {...input} />}
  </div>;
}

function Panel({ title, children }) {
  return <section className="form-panel factory-panel"><h2>{title}</h2>{children}</section>;
}

const rowTitle = (order) => `#${order.id} · ${order.customer}`;
const itemTitle = (plan) => `Plan #${plan.plan.id}`;
const status = (value) => value.toLowerCase().replaceAll("_", " ");
const formatAmount = (value, currency) => value == null ? "Pending" : new Intl.NumberFormat("en-IN", {
  style: "currency", currency,
}).format(value);
const whole = (value) => Number(value);
const asMoney = (value) => value.trim();
const blank = (value) => value === "" ? null : Number(value);

function Action({ children, busy, onClick }) {
  return <button className="btn secondary-btn" type="button" disabled={busy} onClick={onClick}>{children}</button>;
}

function Form({ children, label, busy, onSave }) {
  return <form className="factory-form" onSubmit={(event) => {
    event.preventDefault();
    onSave(Object.fromEntries(new FormData(event.currentTarget)));
  }}>
    <div className="factory-fields">{children}</div>
    <button className="btn primary-btn" disabled={busy}>{label}</button>
  </form>;
}

function ReceiptPanel({ username, request, run, pending, load, currency }) {
  const storageKey = `forgeflow.pendingReceipt.${username}`;
  const readReceipt = () => JSON.parse(localStorage.getItem(storageKey));
  const [receipt, setReceipt] = useState(null);

  useEffect(() => {
    const restore = () => {
      try {
        setReceipt(JSON.parse(localStorage.getItem(storageKey)));
      } catch {
        // Submission reports storage errors before contacting the server.
      }
    };
    restore();
    const onStorage = (event) => {
      if (event.key === storageKey) restore();
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, [storageKey]);

  function submit(values) {
    return run(async () => {
      const reserveReceipt = () => {
        const existing = readReceipt();
        if (existing) return existing;
        if (!values) throw new Error("This receipt has already been acknowledged. Refresh stock before continuing.");
        const payload = { ...values, receiptReference: crypto.randomUUID(),
          lengthMm: whole(values.lengthMm), units: whole(values.units), unitCost: asMoney(values.unitCost) };
        localStorage.setItem(storageKey, JSON.stringify(payload));
        return payload;
      };
      let payload;
      try {
        payload = navigator.locks
          ? await navigator.locks.request(storageKey, reserveReceipt)
          : reserveReceipt();
      } catch (failure) {
        if (!values) throw failure;
        throw new Error("The receipt could not be saved in this browser. Enable site storage and try again.");
      }
      setReceipt(payload);
      const clearReceipt = () => {
        if (readReceipt()?.receiptReference === payload.receiptReference) localStorage.removeItem(storageKey);
        setReceipt(readReceipt());
      };

      let result;
      try {
        result = await request("/factory/stock", { method: "POST", body: JSON.stringify(payload) });
      } catch (failure) {
        if (failure.status === 400) clearReceipt();
        throw failure;
      }
      if (!Number.isInteger(result.firstStockId) || result.units !== payload.units) {
        throw new Error("Receipt confirmation was incomplete. Retry the pending receipt.");
      }
      clearReceipt();
      await load();
      return result;
    }, "Material received.");
  }

  return <Panel title="Receive material">
    {receipt ? <>
      <p>Receipt awaiting confirmation for lot {receipt.origin} · {receipt.units} × {receipt.lengthMm} mm · {receipt.material}.</p>
      <Action busy={pending} onClick={() => submit(null)}>Retry pending receipt</Action>
    </> : <Form label="Receive stock" busy={pending} onSave={submit}>
      <Field label="Material code" name="material" value="AL-30" maxLength="40" />
      <Field label="Supplier lot reference" name="origin" maxLength="100" />
      <Field label="Unit length (mm)" name="lengthMm" type="number" min="1" max="1000000" value="6000" />
      <Field label="Stock units" name="units" type="number" min="1" max="200" value="2" />
      <Field label="Grade" name="grade" maxLength="40" optional />
      <Field label="Profile" name="profile" maxLength="60" optional />
      <Field label="Stock location" name="location" maxLength="100" optional />
      <Field label={`Cost per unit (${currency})`} name="unitCost" type="number" min="0" step="0.01" value="600" />
    </Form>}
  </Panel>;
}

function ScheduleFields({ options, suggestion, initial }) {
  const start = (suggestion?.start || initial?.scheduledStart || "2027-01-12T11:00:00").slice(0, 16);
  const end = (suggestion?.end || initial?.scheduledEnd || "2027-01-12T12:00:00").slice(0, 16);
  return <>
    <Field label="Employee" name="employeeId" value={suggestion?.employeeId ?? initial?.employeeId}
      options={options.employees.map(({ id, name }) => [id, `#${id} · ${name}`])} />
    <Field label="Machine" name="machineId" value={suggestion?.machineId ?? initial?.machineId}
      options={options.machines.map(({ id, name }) => [id, `#${id} · ${name}`])} />
    <Field label="Scheduled start" name="start" type="datetime-local" value={start} />
    <Field label="Scheduled end" name="end" type="datetime-local" value={end} />
  </>;
}

function schedule(values) {
  return { employeeId: whole(values.employeeId), machineId: whole(values.machineId), start: values.start, end: values.end };
}

function RepairPanel({ request, run, pending, load, scenario = false }) {
  const [draft, setDraft] = useState(null);
  const [saved, setSaved] = useState(null);
  return <Panel title={scenario ? "Explore a scheduling disruption" : "Propose a schedule repair"}>
    <p>{scenario ? "Informational only: no live records or planning version are changed." : "Preview a change before approval. Report an actual outage separately under disruptions. The selected assumption applies to this repair."}</p>
    <p>Use an employee or machine ID, an order ID for material delay, or an assignment ID for timing changes. Started and paused work stays protected.</p>
    <Form label={scenario ? "Evaluate scenario" : "Preview repair"} busy={pending} onSave={async (v) => {
      setDraft(null);
      const data = await run(() => request(scenario ? "/factory/scheduling-scenario" : "/factory/repairs/preview", {
        method: "POST", body: JSON.stringify({ kind: v.kind, resourceId: whole(v.resourceId), delayedUntil: v.delayedUntil || null,
          start: v.start, end: v.end, reason: v.reason, extraMinutes: v.extraMinutes ? Number(v.extraMinutes) : null }),
      }));
      setDraft(data);
    }}>
      <Field label="Disruption" name="kind" options={[["EMPLOYEE", "Employee unavailable"], ["MACHINE", "Machine unavailable"], ["DELAY", "Delayed assignment"], ["MATERIAL", "Material delay"], ["DURATION", "Extended operation"]]} />
      <Field label="Employee, machine, order or assignment ID" name="resourceId" type="number" min="1" />
      <Field label="Extra minutes for an extended operation" name="extraMinutes" type="number" min="1" max="1440" optional />
      <Field label="Delayed start or material-ready time" name="delayedUntil" type="datetime-local" optional />
      <Field label="Window start (factory time)" name="start" type="datetime-local" value="2027-01-12T09:00" />
      <Field label="Window end (factory time)" name="end" type="datetime-local" value="2027-01-12T18:00" />
      <Field label="Reason or scenario assumption" name="reason" maxLength="250" />
    </Form>
    {!scenario && <Action busy={pending} onClick={() => run(async () => setSaved(await request("/factory/repairs")))}>Show saved repairs</Action>}
    {saved && <ul className="factory-list">{saved.map((row) => <li key={row.ID}>
      <Action busy={pending} onClick={() => run(async () => setDraft(await request(`/factory/repairs/${row.ID}`)))}>
        Repair from planning version {row.PLANNING_VERSION} · {row.PUBLISHED_AT ? "Published" : "Saved"}
      </Action>
    </li>)}</ul>}
    {draft && <div aria-live="polite">
      <p>Snapshot version {draft.version} · {draft.moved} assignments moved · {draft.unscheduled} jobs unscheduled.</p>
      {draft.result.limitReached && <p>Calculation stopped at its configured limit; feasibility is unknown for the remaining jobs.</p>}
      <p>Assumption: {draft.input.kind} #{draft.input.resourceId}; {draft.input.reason}{draft.input.delayedUntil ? `; delayed until ${draft.input.delayedUntil.replace("T", " ")}` : ""}.</p>
      {draft.affected.map((j) => <p key={j.id}>Current: {j.workOrder}, assignment #{j.id}, employee #{j.employeeId}, machine #{j.machineId}, {j.scheduledStart.replace("T", " ")}–{j.scheduledEnd.replace("T", " ")}.</p>)}
      {draft.protectedJobs.map((j) => <p key={j.id}>Protected: {j.workOrder} is {j.status.toLowerCase()}; use the normal pause/resume workflow.</p>)}
      {draft.result.assignments.map((p) => <p key={p.workOrder}>Proposed for {p.workOrder}: employee #{p.employeeId}, machine #{p.machineId}, {p.start.replace("T", " ")}–{p.end.replace("T", " ")}. Reason: {draft.input.reason}.</p>)}
      {draft.result.unscheduled.map((p) => <p key={p.workOrder}>{p.workOrder} unscheduled: {p.reason} Try a wider window or restore a compatible resource.</p>)}
      {!draft.affected.length && !draft.protectedJobs.length && <p>No matching assignments in this window.</p>}
      {!scenario && draft.moved > 0 && draft.unscheduled === 0 && <Action busy={pending} onClick={async () => {
        const ok = await run(async () => { await request(`/factory/repairs/${draft.id}/publish`, { method: "POST", body: "{}" }); await load(); return true; }, "Repair approved and committed.");
        if (ok) setDraft(null);
      }}>Approve reviewed repair</Action>}
    </div>}
  </Panel>;
}

export default function FactoryWorkspace({ auth, request }) {
  const management = auth.factoryManager || auth.role === "EXECUTIVE";
  const sales = auth.factoryManager || (auth.department === "Sales" && auth.role !== "EXECUTIVE");
  const receiving = auth.factoryManager || (auth.department === "Inventory" && auth.role !== "EXECUTIVE");
  const shipping = auth.factoryManager || (auth.department === "Dispatch" && auth.role !== "EXECUTIVE");
  const canPlan = auth.canPlan;
  const tabs = [
    [sales || canPlan || management || shipping || auth.canViewFinance || auth.canInspect, "Orders"],
    [receiving || canPlan || management, "Stock"],
    [sales || canPlan || management, "Products"],
    [auth.factoryManager || auth.department === "Sales", "Order selection"],
    [auth.canProcure || receiving, "Procurement"],
    [canPlan || management, "Plans"],
    [true, "Production"],
    [true, "Inbox"],
    [canPlan || management, "Scenario"],
    [management, "Sandbox"],
    [management, "History"],
    [auth.canViewFinance, "Executive"],
  ].filter(([visible]) => visible).map(([, name]) => name);
  const [tab, setTab] = useState(tabs[0]);
  const [data, setData] = useState(null);
  const currency = data?.operatingContext?.currency ?? "INR";
  const amount = (value) => formatAmount(value, currency);
  const [options, setOptions] = useState({ employees: [], machines: [] });
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [inbox, setInbox] = useState(null);
  const [selected, setSelected] = useState([]);
  const [products, setProducts] = useState([]);
  const [productEnquiries, setProductEnquiries] = useState({});
  const [enquiryType, setEnquiryType] = useState("cutting");
  const [proposal, setProposal] = useState(null);
  const [scenario, setScenario] = useState(null);
  const [baseline, setBaseline] = useState("");
  const [instructions, setInstructions] = useState({});
  const [history, setHistory] = useState(null);
  const [stockSearch, setStockSearch] = useState("");
  const [stockStatus, setStockStatus] = useState("");
  const [stockControlHistory, setStockControlHistory] = useState({});
  const [costs, setCosts] = useState({});
  const [financialHistory, setFinancialHistory] = useState({});
  const [suggestion, setSuggestion] = useState(null);
  const [scheduleDraft, setScheduleDraft] = useState(null);
  const [savedSchedules, setSavedSchedules] = useState(null);

  async function refreshProducts() { setProducts(await request("/factory/products")); }

  async function load() {
    setData(await request("/factory"));
    if (canPlan) setOptions(await request("/assignments/options"));
    if (sales || canPlan || management) await refreshProducts();
  }
  useEffect(() => {
    let mounted = true;
    load().catch((failure) => { if (mounted) setError(failure.message); });
    return () => { mounted = false; };
  }, []);
  async function run(work, success, onFailure) {
    setPending(true);
    setError("");
    setNotice("");
    try {
      const response = await work();
      if (success) setNotice(success);
      return response;
    } catch (failure) {
      setError(failure.message);
      onFailure?.(failure);
      return null;
    } finally {
      setPending(false);
    }
  }
  function post(path, data, message) {
    return run(async () => {
      const result = await request("/factory" + path, { method: "POST", body: JSON.stringify(data ?? {}) });
      await load();
      setSuggestion(null);
      setCosts({});
      return result;
    }, message, (failure) => {
      if (failure.data?.suggestedStart) {
        const attempted = data.schedule ?? data;
        setSuggestion({ path, employeeId: attempted.employeeId, machineId: attempted.machineId,
          start: failure.data.suggestedStart, end: failure.data.suggestedEnd });
      }
    });
  }

  async function productDetails(orderId) {
    const details = await request(`/factory/product-enquiries/${orderId}`);
    setProductEnquiries((previous) => ({ ...previous, [orderId]: details }));
    return details;
  }

  function changeProductQuote(orderId, suffix, payload, message) {
    return run(async () => {
      await request(`/factory/product-enquiries/${orderId}/quotes${suffix}`, { method: "POST", body: JSON.stringify(payload) });
      await productDetails(orderId);
      await load();
    }, message);
  }

  const suggestedFor = (path) => suggestion?.path === path ? suggestion : null;
  const id = (order) => `/orders/${order.id}`;
  const pId = (plan) => `/plans/${plan.plan.id}`;
  const visibleStock = (data?.stock ?? []).filter((unit) =>
    (!stockStatus || unit.status === stockStatus) &&
      [unit.material, unit.grade, unit.profile, unit.location, unit.lengthMm, unit.origin].some((value) =>
        value != null && String(value).toLocaleLowerCase().includes(stockSearch.trim().toLocaleLowerCase())));
  const approved = data?.orders.filter((order) => order.status === "APPROVED" && !order.productEnquiry) ?? [];
  const checked = selected.filter((value) => approved.some((order) => order.id === value));
  function planner(values) {
    return { orderIds: checked, kerfMm: whole(values.kerf), strategy: values.strategy };
  }

  const planningFields = <>
    <fieldset className="factory-order-picker">
      <legend>Approved orders with the same material</legend>
      {approved.map((order) => <label key={order.id}>
        <input type="checkbox" checked={checked.includes(order.id)}
          onChange={(event) => setSelected(event.target.checked ? [...checked, order.id] : checked.filter((value) => value !== order.id))} />
        {rowTitle(order)} · {order.material} · {order.quantity} × {order.lengthMm} mm
      </label>)}
      {!approved.length && <p>No approved orders available for planning.</p>}
    </fieldset>
    <Field label="Saw kerf (mm)" name="kerf" type="number" min="0" max="999999" value="3" />
    <Field label="Cutting strategy" name="strategy" options={[["FIRST_FIT", "First fit decreasing"], ["BEST_FIT", "Best fit decreasing"]]} />
  </>;

  return <div className="content factory-workspace">
    <div className="page-heading"><h1>Factory journey</h1><p>{auth.department} · Factory time {data?.zone || "loading…"}</p></div>
    {data?.operatingContext?.status === "ON_HOLD" && <p className="notice" role="status">The factory is on hold for new work.</p>}
    <nav className="factory-tabs" aria-label="Factory journey">
      {tabs.map((name) => <button type="button" key={name} aria-current={name === tab ? "page" : undefined}
        className={`btn ${name === tab ? "primary-btn" : "secondary-btn"}`}
        onClick={() => { setTab(name); setError(""); setNotice(""); setSuggestion(null); }}>
        {name}
      </button>)}
    </nav>
    {error && <p className="notice error" role="alert">{error}</p>}
    {notice && <p className="notice success" role="status">{notice}</p>}
    {suggestion && <p className="notice info-note" role="status">
      Next available slot: {suggestion.start.replace("T", " ")} to {suggestion.end.replace("T", " ")}.
      Review the suggested times in the schedule form before submitting.
    </p>}
    {!data && !error && <p role="status">Loading factory records…</p>}

    {data && tab === "Orders" && <>
      {sales && <Panel title="New enquiry">
        {products.length > 0 && <label className="field">Enquiry type
          <select className="form-select" aria-label="Enquiry type" value={enquiryType} onChange={(event) => setEnquiryType(event.target.value)}>
            <option value="cutting">Cut-to-length pieces</option><option value="product">Manufactured product</option>
          </select>
        </label>}
        {enquiryType === "product" ? <Form label="Create product enquiry" busy={pending} onSave={(v) => run(async () => {
          const details = await request("/factory/product-enquiries", { method: "POST", body: JSON.stringify({
            ...v, quantity: whole(v.quantity), productRevision: whole(v.productRevision),
          }) });
          setProductEnquiries((previous) => ({ ...previous, [details.id]: details }));
          await load();
        }, "Product enquiry created.")}>
          <Field label="Customer" name="customer" maxLength="100" />
          <Field label="Product revision" name="productRevision"
            options={products.map((product) => [product.id, `${product.code} · ${product.name} · revision ${product.revision}`])} />
          <Field label="Product quantity" name="quantity" type="number" min="1" max="2000" />
          <Field label="Requested delivery date" name="deliveryDate" type="date" />
        </Form> : <Form label="Create enquiry" busy={pending} onSave={(v) => post("/orders",
          { ...v, lengthMm: whole(v.lengthMm), quantity: whole(v.quantity) }, "Enquiry created.")}>
          <Field label="Customer" name="customer" maxLength="100" />
          <Field label="Material code" name="material" value="AL-30" maxLength="40" />
          <Field label="Piece length (mm)" name="lengthMm" type="number" min="1" max="1000000" value="2800" />
          <Field label="Quantity" name="quantity" type="number" min="1" max="2000" value="2" />
        </Form>}
      </Panel>}
      {auth.factoryManager && <Panel title="Inspection criteria">
        <Form label="Add inspection criterion" busy={pending} onSave={(v) => post("/inspection-criteria", v, "Inspection criterion saved.")}>
          <Field label="Criterion name" name="label" maxLength="100" />
          <Field label="Inspection instruction" name="instruction" maxLength="250" />
        </Form>
      </Panel>}
      {!data.orders.length && <p>No orders recorded.</p>}
      {data.orders.map((order) => {
        const terminal = ["CANCELLED", "CLOSED"].includes(order.status);
        return <Panel title={rowTitle(order)} key={order.id}>
        <p>{order.productEnquiry ? `${order.quantity} products` : `${order.material} · ${order.quantity} × ${order.lengthMm} mm`}
          {" · "}<strong>{status(terminal || order.status === "DISPATCHED" ? order.status : order.qualityState ?? order.status)}</strong>
          {order.dispatchRef && ` · Dispatch ${order.dispatchRef}`}</p>
        {order.sellingPrice != null && <p>Quote {amount(order.sellingPrice)} · Estimated cost {amount(order.quotedCost)}</p>}
        {order.productEnquiry && <>
          <Action busy={pending} onClick={() => run(() => productDetails(order.id))}>Show product and quotations</Action>
          {productEnquiries[order.id] && <ProductQuoteDetails details={productEnquiries[order.id]} amount={amount}
            sales={sales && !terminal} canApprove={auth.canApproveQuote && !terminal} pending={pending}
            changeQuote={(suffix, payload, message) => changeProductQuote(order.id, suffix, payload, message)} />}
        </>}
        {!order.productEnquiry && sales && ["ENQUIRY", "QUOTED"].includes(order.status) && <Form label="Save quotation" busy={pending}
          onSave={(v) => post(id(order) + "/quote", { sellingPrice: asMoney(v.sellingPrice), estimatedCost: asMoney(v.estimatedCost) }, "Quotation saved.")}>
          <Field label={`Selling price (${currency})`} name="sellingPrice" type="number" step="0.01" min="0" value={order.sellingPrice ?? "2500"} />
          <Field label={`Estimated cost (${currency})`} name="estimatedCost" type="number" step="0.01" min="0" value={order.quotedCost ?? "1200"} />
        </Form>}
        {!order.productEnquiry && auth.canApproveQuote && order.status === "QUOTED" && <Action busy={pending}
          onClick={() => post(id(order) + "/approve", {}, "Order approved.")}>Approve quotation</Action>}
        {["PRODUCED", "PASSED", "REJECTED", "DISPATCHED", "CLOSED"].includes(order.status) &&
          (auth.canInspect || shipping || sales || auth.canViewFinance) &&
          <FulfilmentPanel request={request} orderId={order.id} auth={auth} readOnly={terminal} Field={Field} Form={Form} refreshOrders={load} />}
        {auth.canViewFinance && ["PRODUCED", "PASSED", "REJECTED", "DISPATCHED", "CLOSED"].includes(order.status) &&
          <BillingPanel request={request} orderId={order.id} auth={auth} readOnly={terminal} Field={Field} Form={Form} amount={amount} />}
        {auth.canRecordFinance && !terminal && order.sellingPrice != null && <Form label="Record payment or expense" busy={pending}
          onSave={(v) => post(id(order) + "/financial-records", { ...v, amount: asMoney(v.amount) }, "Financial record saved.")}>
          <Field label="Record type" name="kind" options={[["PAYMENT", "Customer payment"], ["EXPENSE", "Order expense"]]} />
          <Field label={`Amount (${currency})`} name="amount" type="number" min="0.01" step="0.01" />
          <Field label="Transaction date" name="date" type="date" />
          <Field label="Unique reference" name="reference" maxLength="100" />
        </Form>}
        {auth.canViewFinance && <Action busy={pending} onClick={() => run(async () => {
          const records = await request("/factory" + id(order) + "/financial-records");
          setFinancialHistory((previous) => ({ ...previous, [order.id]: records }));
        })}>Show financial history</Action>}
        {financialHistory[order.id] && <ul className="factory-list">{financialHistory[order.id].map((entry) => <li key={entry.ID}>
          #{entry.ID} · {entry.KIND} · {amount(entry.AMOUNT)} · {String(entry.RECORD_DATE).slice(0, 10)}
          {entry.REFERENCE ? ` · ${entry.REFERENCE}` : ` · Reverses #${entry.REVERSED_ID} · ${entry.REASON}`} · {entry.ACTOR}
          {auth.canReverseFinance && !terminal && entry.AMOUNT > 0 && !financialHistory[order.id].some((r) => r.REVERSED_ID === entry.ID) &&
            <Form label="Reverse record" busy={pending} onSave={async (v) => {
              const result = await post(id(order) + `/financial-records/${entry.ID}/reverse`, v, "Reversal recorded.");
              if (result) setFinancialHistory((previous) => ({ ...previous, [order.id]: null }));
            }}><Field label="Reason for reversal" name="reason" maxLength="250" /></Form>}
        </li>)}</ul>}
        {auth.canViewFinance && <Action busy={pending} onClick={() => run(async () => {
          const cost = await request("/factory" + id(order) + "/cost-comparison");
          setCosts((previous) => ({ ...previous, [order.id]: cost }));
        })}>Show cost summary</Action>}
        {costs[order.id] && <CostSummary cost={costs[order.id]} />}
        {auth.factoryManager && <OrderLifecycle request={request} orderId={order.id} Field={Field} Form={Form} amount={amount} refresh={load} />}
      </Panel>;
      })}
    </>}

    {data && tab === "Products" && <ProductCatalogue request={request} canPublish={auth.factoryManager} products={products} refreshProducts={refreshProducts} />}

    {data && tab === "Order selection" && <OrderSelection request={request} canPublish={auth.factoryManager}
      orders={data.orders.filter((order) => order.productEnquiry && order.status === "QUOTED")} currency={currency} Field={Field} onPublished={load} />}

    {data && tab === "Procurement" && <Procurement request={request} auth={auth} Field={Field} Form={Form} currency={currency} />}

    {data && tab === "Sandbox" && <Sandbox request={request}
      orders={data.orders.filter((order) => order.productEnquiry && order.status === "QUOTED")}
      products={products} currency={currency} Field={Field} />}

    {data && tab === "Executive" && <Executive request={request} auth={auth} Field={Field} Form={Form} />}

    {data && tab === "Stock" && <>
      {receiving && <ReceiptPanel username={auth.username} request={request} run={run} pending={pending} load={load} currency={currency} />}
      <Panel title="Traceable stock">
        <div className="factory-fields">
          <label className="field">Search stock<input className="form-control" value={stockSearch}
            placeholder="Material, grade, profile, length or location" onChange={(event) => setStockSearch(event.target.value)} /></label>
          <label className="field">Filter by status<select className="form-select" value={stockStatus} onChange={(event) => setStockStatus(event.target.value)}>
            <option value="">All statuses</option>
            {[...new Set(data.stock.map((unit) => unit.status))].sort().map((value) => <option key={value} value={value}>{status(value)}</option>)}
          </select></label>
        </div>
        {visibleStock.length ? <ul className="factory-list">{visibleStock.map((unit) => <li key={unit.id}>
          #{unit.id} · {unit.material} · {unit.lengthMm} mm · {status(unit.status)} · Lot {unit.origin}
          {unit.parentId ? ` · Remnant from #${unit.parentId}` : unit.remnant ? " · Remnant" : ""}
          {unit.cost != null ? ` · ${amount(unit.cost)}` : ""}
          {unit.grade && ` · Grade ${unit.grade} · ${unit.profile}`}{unit.location && ` · ${unit.location}`}
          {receiving && ["AVAILABLE", "ISSUED", "QUARANTINED"].includes(unit.status) && <Form label="Adjust stock status" busy={pending}
            onSave={(values) => post(`/stock/${unit.id}/control`, values, "Stock status updated.")}>
            <Field label="Adjustment" name="action" options={unit.status === "AVAILABLE"
              ? [["ISSUE", "Issue"], ["QUARANTINE", "Quarantine"]]
              : unit.status === "ISSUED" ? [["RELEASE", "Return to availability"], ["QUARANTINE", "Quarantine"]]
                : [["RELEASE", "Release quarantine"], ...(auth.factoryManager ? [["SCRAP", "Scrap unit"]] : [])]} />
            <Field label="Adjustment reason" name="reason" maxLength="250" />
          </Form>}
          {(receiving || auth.role === "EXECUTIVE") && <Action busy={pending} onClick={() => run(async () => {
            const rows = await request(`/factory/stock/${unit.id}/control-history`);
            setStockControlHistory((previous) => ({ ...previous, [unit.id]: rows }));
          })}>Show stock adjustments</Action>}
          {stockControlHistory[unit.id] && (stockControlHistory[unit.id].length ? <ul className="factory-list">
            {stockControlHistory[unit.id].map((entry) => <li key={entry.ID}>
              {status(entry.PRIOR_DISPOSITION)} → {status(entry.NEW_DISPOSITION)} · {entry.REASON} · {entry.ACTOR}
            </li>)}
          </ul> : <p>No adjustments recorded.</p>)}
          {receiving && unit.status === "AVAILABLE" && !unit.parentId && !unit.remnant && <Form label="Return whole unit to supplier" busy={pending}
            onSave={(v) => post(`/stock/${unit.id}/return`, v, "Supplier return recorded.")}>
            <Field label="Supplier return reference" name="reference" maxLength="100" />
            <Field label="Reason for return" name="reason" maxLength="250" />
          </Form>}
        </li>)}</ul> : <p>No stock matches these filters.</p>}
      </Panel>
    </>}

    {data && tab === "Plans" && <>
      {canPlan && <Panel title="Generate cutting proposal">
        <Form label="Generate proposal" busy={pending || !checked.length} onSave={async (v) => {
          const plan = await post("/plans", planner(v), "Cutting proposal saved. Stock is still available.");
          if (plan) setProposal(plan.plan.id);
        }}>{planningFields}</Form>
      </Panel>}
      {!data.plans.length && <p>No saved cutting plans.</p>}
      {data.plans.map((plan) => <Panel title={itemTitle(plan)} key={plan.plan.id}>
        <p>{status(plan.plan.status)} · {status(plan.plan.strategy)} · {plan.plan.kerfMm} mm per cut
          {plan.plan.workOrder && ` · ${plan.plan.workOrder}`}</p>
        <details open={proposal === plan.plan.id || undefined}>
          <summary>{plan.bars.length} stock units · Orders {plan.orders.join(", ")}</summary>
          <ul className="factory-list">{plan.bars.map((bar) => <li key={bar.stockId}>
            Stock #{bar.stockId} · {bar.stockLength} mm · {bar.remaining} mm {bar.remaining >= plan.remnantMinimumMm ? "reusable tail" : bar.remaining > 0 ? "scrap" : "remaining"} · {Object.entries(bar.cuts)
              .map(([order, quantity]) => `${quantity} pieces for #${order}`).join(", ")}
          </li>)}</ul>
        </details>
        {canPlan && plan.plan.status === "PROPOSED" && <Action busy={pending}
          onClick={() => post(pId(plan) + "/approve", {}, "Plan approved and stock reserved.")}>Approve and reserve</Action>}
        {canPlan && plan.plan.status === "APPROVED" && <Action busy={pending}
          onClick={() => post(pId(plan) + "/publish", {}, "Production plan published.")}>Publish production plan</Action>}
        {canPlan && plan.plan.status === "PUBLISHED" && !data.jobs.some((job) =>
          job.workOrder === plan.plan.workOrder && ["ASSIGNED", "IN_PROGRESS", "PAUSED", "COMPLETED"].includes(job.status)) &&
          <Form label="Assign production" busy={pending || !options.employees.length || !options.machines.length}
            onSave={(v) => post(pId(plan) + "/assign", schedule(v), "Production assigned.")}>
            <ScheduleFields key={suggestedFor(pId(plan) + "/assign")?.start}
              options={options} suggestion={suggestedFor(pId(plan) + "/assign")} />
          </Form>}
        {canPlan && ["PROPOSED", "APPROVED", "PUBLISHED"].includes(plan.plan.status) &&
          <details><summary>Cancel plan</summary>
            <Form label="Confirm cancellation" busy={pending} onSave={(v) => post(pId(plan) + "/cancel", v, "Plan cancelled.")}>
              <Field label="Cancellation reason" name="reason" maxLength="250" />
            </Form>
          </details>}
      </Panel>)}
    </>}

    {data && tab === "Inbox" && <Panel title="Operational notifications">
      <Action busy={pending} onClick={() => run(async () => setInbox(await request("/factory/notifications")))}>Load inbox</Action>
      {inbox && (inbox.length > 0 ? <ul className="factory-list">{inbox.map((item) => {
        const destination = ({ ASSIGNMENT: "Production", PRODUCTION: "Production", PROCUREMENT: "Procurement",
          QUALITY: "Orders", DISPATCH: "Orders", ORDER: "Orders" })[item.KIND];
        return <li key={item.ID}>{item.KIND.toLowerCase()} · {item.SUBJECT} · {item.READ_AT ? "Read" : "Unread"}
          {tabs.includes(destination) && <Action busy={pending} onClick={() => setTab(destination)}>Open {destination}</Action>}
          {!item.READ_AT && <Action busy={pending} onClick={() => run(async () => {
            await request(`/factory/notifications/${item.ID}/read`, { method: "POST", body: "{}" });
            setInbox(await request("/factory/notifications"));
          })}>Mark as read</Action>}
        </li>;
      })}</ul> : <p>No notifications.</p>)}
    </Panel>}

    {data && tab === "Production" && <>
      {canPlan && <RepairPanel request={request} run={run} pending={pending} load={load} />}
      {canPlan && <Panel title="Generate production schedule">
        <p>Preview published, ready cutting work for one factory day. Enter the estimated duration for each job. A proposal is temporary and must be published explicitly.</p>
        <Form label="Preview schedule" busy={pending} onSave={async (v) => {
          setScheduleDraft(null);
          const result = await run(() => request("/factory/schedules/preview", { method: "POST", body: JSON.stringify({
            start: v.start, end: v.end, durationSeconds: whole(v.durationMinutes) * 60,
          }) }));
          setScheduleDraft(result);
        }}>
          <Field label="Window start (factory time)" name="start" type="datetime-local" value="2027-01-12T09:00" />
          <Field label="Window end (factory time)" name="end" type="datetime-local" value="2027-01-12T18:00" />
          <Field label="Estimated minutes per job" name="durationMinutes" type="number" min="1" max="1440" value={data.operatingContext.defaultOperationMinutes} />
        </Form>
        <Action busy={pending} onClick={() => run(async () => setSavedSchedules(await request("/factory/schedules")))}>Show saved schedules</Action>
        {savedSchedules && <ul className="factory-list">{savedSchedules.map((row) => <li key={row.ID}>
          <Action busy={pending} onClick={() => run(async () => setScheduleDraft(await request(`/factory/schedules/${row.ID}`)))}>
            Schedule from planning version {row.PLANNING_VERSION} · {row.PUBLISHED_AT ? "Published" : "Saved"}
          </Action>
        </li>)}</ul>}
        {scheduleDraft && <div aria-live="polite">
          <p>Snapshot version {scheduleDraft.version}. Review assignments before publishing.</p>
          {scheduleDraft.result.limitReached && <p>Calculation stopped at its configured limit; narrow the planning scope. This preview cannot be published.</p>}
          {scheduleDraft.result.assignments.map((a) => <p key={a.workOrder}>{a.workOrder}: employee #{a.employeeId}, machine #{a.machineId}, {a.start.replace("T", " ")}–{a.end.replace("T", " ")}</p>)}
          {scheduleDraft.result.unscheduled.map((a) => <p key={a.workOrder}>{a.workOrder} unscheduled: {a.reason}</p>)}
          {!scheduleDraft.result.assignments.length && <p>No assignments can be published from this preview.</p>}
          {!!scheduleDraft.result.assignments.length && !scheduleDraft.result.limitReached && <Action busy={pending} onClick={async () => {
            const ok = await run(async () => { await request(`/factory/schedules/${scheduleDraft.id}/publish`, { method: "POST", body: "{}" }); await load(); return true; }, "Schedule published.");
            if (ok) setScheduleDraft(null);
          }}>Publish reviewed assignments</Action>}
        </div>}
      </Panel>}
      {canPlan && <Panel title="Resource disruptions">
        {data.disruptions.length > 0 && <ul className="factory-list">{data.disruptions.map((row) =>
          <li key={`${row.KIND}-${row.RESOURCE_ID}`}>{row.KIND} #{row.RESOURCE_ID} · {row.REASON}</li>)}</ul>}
        <Form label="Save disruption update" busy={pending} onSave={(v) => post("/disruptions",
          { ...v, resourceId: whole(v.resourceId), resolved: v.resolved === "true" }, "Resource disruption updated.")}>
          <Field label="Resource type" name="kind" options={[["EMPLOYEE", "Employee"], ["MACHINE", "Machine"]]} />
          <Field label="Resource ID" name="resourceId" type="number" min="1" />
          <Field label="Update" name="resolved" options={[["false", "Report unavailable"], ["true", "Resolve disruption"]]} />
          <Field label="Reason" name="reason" maxLength="250" />
        </Form>
      </Panel>}
      {!data.jobs.length && <p>No production jobs in your workspace.</p>}
      {data.jobs.map((job) => <Panel title={`${job.workOrder} · Assignment #${job.id}`} key={job.id}>
        <p>{status(job.status)} · Employee #{job.employeeId} · Machine #{job.machineId} · {job.scheduledStart.replace("T", " ")}
          {" to "}{job.scheduledEnd.replace("T", " ")} planned in factory time</p>
        {job.timing && <JobTiming timing={job.timing} zone={data.zone} />}
        {!["REPLACED", "CANCELLED"].includes(job.status) && <Action busy={pending} onClick={() => run(async () => {
          const rows = await request(`/factory/jobs/${job.id}/instructions`);
          setInstructions((data) => ({ ...data, [job.id]: rows }));
        })}>Show cutting instructions</Action>}
        {(job.employeeId === auth.employeeId || auth.factoryManager || (canPlan && job.skill === "CUTTING")) &&
          <ShopFloorReport request={request} auth={auth} job={job} Field={Field} Form={Form} />}
        {job.operation && <p>Routed operation {job.operation} · {job.skill}</p>}
        {job.operation && job.skill === "CUTTING" && (job.employeeId === auth.employeeId || canPlan) &&
          <RoutedMaterial request={request} job={job} auth={auth} Field={Field} Form={Form} />}
        {instructions[job.id] && <ul className="factory-list">{instructions[job.id].map((row) =>
          <li key={`${row.stockId}:${row.orderId}`}>
            Stock #{row.stockId} · {row.material} · Cut {row.quantity} × {row.lengthMm} mm for order #{row.orderId}
            {" "}· {row.kerfMm} mm per cut
          </li>)}</ul>}
        {auth.employeeId === job.employeeId && ({"ASSIGNED": ["start"], "IN_PROGRESS": ["pause", "complete"], "PAUSED": ["resume"]}[job.status] || [])
          .map((action) => <Action key={action} busy={pending} onClick={() =>
            post(`/jobs/${job.id}/transition/${action}`, {}, "Production status updated.")}>
            {action[0].toUpperCase() + action.slice(1)} work
          </Action>)}
        {canPlan && job.status === "ASSIGNED" && <details><summary>Reassign unstarted work</summary>
          <Form label="Save reassignment" busy={pending} onSave={(v) => post(`/jobs/${job.id}/reassign`,
            { schedule: schedule(v), reason: v.reason, priorityOverride: v.priorityOverride === "true" }, "Work reassigned.")}>
            <ScheduleFields key={suggestedFor(`/jobs/${job.id}/reassign`)?.start}
              options={options} suggestion={suggestedFor(`/jobs/${job.id}/reassign`)} initial={job} />
            <Field label="Reassignment reason" name="reason" maxLength="250" />
            {auth.factoryManager && <Field label="Approval type" name="priorityOverride"
              options={[["false", "Routine reassignment"], ["true", "Manager priority override"]]} />}
          </Form>
        </details>}
      </Panel>)}
    </>}

    {data && tab === "Scenario" && <RepairPanel request={request} run={run} pending={pending} load={load} scenario />}
    {data && tab === "Scenario" && <Panel title="Compare stock availability">
      <p>Test the same demand with one stock unit unavailable. The comparison leaves live records untouched.</p>
      <Form label="Compare scenario" busy={pending || (!baseline && !checked.length)} onSave={(v) => run(async () => {
        setScenario(null);
        const result = await request("/factory/scenario", { method: "POST", body: JSON.stringify({
          proposal: { ...planner(v), orderIds: baseline
            ? data.plans.find(({ plan }) => plan.id === Number(baseline)).orders : checked },
          excludedStockId: blank(v.excluded), currentPlanId: blank(baseline),
        }) });
        setScenario(result);
      })}>
        <div className="field factory-field"><label htmlFor="scenario-baseline">Current cutting plan</label>
          <select id="scenario-baseline" className="form-select" value={baseline} onChange={(event) => {
            setBaseline(event.target.value);
            setScenario(null);
          }}>
            <option value="">Calculate from approved orders</option>
            {data.plans.filter(({ plan }) => ["PROPOSED", "APPROVED", "PUBLISHED"].includes(plan.status))
              .map((plan) => <option key={plan.plan.id} value={plan.plan.id}>{itemTitle(plan)} · {status(plan.plan.status)}</option>)}
          </select>
        </div>
        {!baseline && planningFields}
        {baseline && <>
          <Field label="Scenario saw kerf (mm)" name="kerf" type="number" min="0" max="999999"
            value={data.plans.find(({ plan }) => plan.id === Number(baseline))?.plan.kerfMm ?? 3} key={baseline} />
          <Field label="Scenario cutting strategy" name="strategy"
            options={[["FIRST_FIT", "First fit decreasing"], ["BEST_FIT", "Best fit decreasing"]]} />
        </> }
        <Field label="Stock unit ID to exclude" name="excluded" type="number" min="1" />
      </Form>
      {scenario?.infeasibleReason && <p role="status">Hypothetical plan could not be packed. {scenario.infeasibleReason}</p>}
      {scenario?.proposed && <p role="status">Hypothetical plan uses {scenario.proposed.bars.length} units
        {" "}({scenario.barsDifference >= 0 ? "+" : ""}{scenario.barsDifference} vs current)
        and leaves {scenario.proposed.remainingMm} mm of stock tails ({scenario.remnantDifferenceMm} mm difference).</p>}
    </Panel>}

    {data && tab === "History" && <Panel title="Audit and material movements">
      <Action busy={pending} onClick={() => run(async () => setHistory(await request("/factory/history")))}>Load recent history</Action>
      {history && <>
        <h3>Audit events</h3>
        <ul className="factory-list">{history.audit.map((row) =>
          <li key={row.ID}>{row.ACTION} · {row.SUBJECT} · {row.ACTOR}{row.DETAIL ? ` · ${row.DETAIL}` : ""}</li>)}</ul>
        <h3>Supplier returns</h3>
        <ul className="factory-list">{history.returns.map((row) => <li key={row.STOCK_ID}>
          Stock #{row.STOCK_ID} · {row.RETURN_REF} · {row.REASON} · {row.ACTOR}
        </li>)}</ul>
        <h3>Stock movements</h3>
        <ul className="factory-list">{history.movements.map((row) =>
          <li key={row.ID}>{row.ACTION} · Stock #{row.STOCK_ID}{row.PLAN_ID ? ` · Plan #${row.PLAN_ID}` : ""} · {row.ACTOR}</li>)}</ul>
      </>}
    </Panel>}
  </div>;
}

function ProductQuoteDetails({ details, amount, sales, canApprove, pending, changeQuote }) {
  const quote = details.quotations[0];
  return <div>
    <p>{details.productName} · Requested delivery {details.deliveryDate}</p>
    <ul className="factory-list">{details.components.map((part) => <li key={part.code}>
      {part.code} · {part.quantity} × {part.lengthMm} mm · {part.material} · {part.grade} · {part.profile}
    </li>)}</ul>
    <ul className="factory-list">{details.feasibilityWarnings.map((warning) => <li key={warning}>{warning}</li>)}</ul>
    {quote && <>
      <p>Quote {quote.version} · {status(quote.status)} · Valid through {quote.validUntil} · {amount(quote.price)}</p>
      <p>Estimated material {amount(quote.materialCost)} · Labour {amount(quote.labourCost)} · Machine {amount(quote.machineCost)}
        {" · "}Other {amount(quote.otherDirectCost)} · Total {amount(quote.totalCost)}</p>
      {canApprove && quote.status === "DRAFT" && <Action busy={pending}
        onClick={() => changeQuote(`/${quote.version}/approve`, {}, "Product quotation approved.")}>Approve product quotation</Action>}
      {sales && quote.status === "APPROVED" && <Action busy={pending}
        onClick={() => changeQuote(`/${quote.version}/accept`, {}, "Customer acceptance recorded.")}>Record customer acceptance</Action>}
      {sales && ["DRAFT", "APPROVED"].includes(quote.status) && <Action busy={pending}
        onClick={() => changeQuote(`/${quote.version}/reject`, {}, "Product quotation rejected.")}>Reject quotation</Action>}
      {sales && ["DRAFT", "APPROVED", "ACCEPTED"].includes(quote.status) && <Action busy={pending}
        onClick={() => changeQuote(`/${quote.version}/cancel`, {}, "Product quotation cancelled.")}>Cancel quotation</Action>}
    </>}
    {sales && (!quote || ["DRAFT", "APPROVED", "REJECTED"].includes(quote.status)) && <Form
      label={quote ? "Create revised quotation" : "Calculate quotation"} busy={pending}
      onSave={(v) => changeQuote("", v, "Product quotation calculated.")}>
      <Field label="Selling price" name="price" type="number" min="0" step="0.01" value={quote?.price} />
      <Field label="Other direct costs" name="otherDirectCost" type="number" min="0" step="0.01" value={quote?.otherDirectCost ?? "0"} />
      <Field label="Valid through" name="validUntil" type="date" max={details.deliveryDate} value={quote?.validUntil} />
    </Form>}
    {details.quotations.length > 1 && <details><summary>Earlier quotations</summary>
      <ul className="factory-list">{details.quotations.slice(1).map((past) => <li key={past.version}>
        Quote {past.version} · {status(past.status)} · {amount(past.price)} · Estimated cost {amount(past.totalCost)}
      </li>)}</ul>
    </details>}
  </div>;
}

function JobTiming({ timing, zone }) {
  const format = new Intl.DateTimeFormat(undefined, {
    timeZone: zone, year: "numeric", month: "short", day: "numeric", hour: "numeric", minute: "2-digit", second: "2-digit",
  });
  const recorded = [
    ["Started", timing.actualStartedAt], ["Last paused", timing.lastPausedAt],
    ["Last resumed", timing.lastResumedAt], ["Finished", timing.actualFinishedAt],
  ].filter(([, instant]) => instant);
  return <>
    {recorded.length > 0 && <p>{recorded.map(([label, instant]) => `${label} ${format.format(new Date(instant))}`).join(" · ")}</p>}
    {timing.overrun && <p role="status">{timing.actualFinishedAt ? "Finished after the planned end." :
      "Active work has overrun its slot. Preview a repair for the affected upcoming assignments."}</p>}
  </>;
}

function CostSummary({ cost: comparison }) {
  const { totals: cost, fullOrder, delivered, components, sources } = comparison;
  const amount = (value) => value == null ? "Pending" : formatAmount(value, cost.currency);
  const mm = (value) => value == null ? "Pending" : `${value} mm`;
  return <div className="factory-cost">
    <p>Costs recorded as of {new Date(comparison.asOf).toLocaleString()} · {fullOrder.orderedUnits} ordered
      {comparison.quoteVersion != null && ` · Quote version ${comparison.quoteVersion}`}</p>
    <div className="table-responsive">
      <table className="table">
        <caption>Estimated and recorded costs for the full order. Variance is recorded cost minus estimate.</caption>
        <thead><tr><th scope="col">Cost</th><th scope="col">Estimated</th><th scope="col">Recorded</th><th scope="col">Variance</th></tr></thead>
        <tbody>{components.map((row) => <tr key={row.name}>
          <th scope="row">{row.name}</th>
          <td>{row.estimated == null ? "No estimate breakdown" : amount(row.estimated)}</td>
          <td>{amount(row.recorded)}{row.state === "PARTIAL" && " so far"}</td>
          <td>{row.variance == null ? "Unavailable" : amount(row.variance)}</td>
        </tr>)}
          <tr><th scope="row">Direct cost</th><td>{amount(fullOrder.estimatedDirectCost)}</td>
            <td>{amount(fullOrder.recordedDirectCost)}</td><td>{amount(fullOrder.variance)}</td></tr>
        </tbody>
      </table>
    </div>
    {delivered.units > 0 && <p>Allocated to {delivered.units} delivered units · {amount(delivered.estimatedDirectCost)} estimated ·
      {" "}{amount(delivered.recordedDirectCost)} recorded · {amount(delivered.variance)} variance</p>}
    <dl>
      <dt>Quoted revenue</dt><dd>{amount(cost.quotedRevenue)}</dd>
      <dt>Payments received</dt><dd>{amount(cost.paymentsReceived)}</dd>
      <dt>Modeled contribution at dispatch</dt><dd>{amount(cost.modeledContribution)}</dd>
      <dt>Finished length</dt><dd>{mm(cost.finishedLengthMm)}</dd>
      <dt>Allocated planned input</dt><dd>{mm(cost.plannedInputShareMm)}</dd>
      <dt>Actual material used including kerf</dt><dd>{mm(cost.actualMaterialUsedMm)}</dd>
      <dt>Kerf loss</dt><dd>{mm(cost.actualKerfMm)}</dd>
    </dl>
    <details><summary>Recorded cost sources</summary>
      <ul className="factory-list">
        {sources.material.map((row) => <li key={`${row.source}-${row.id}`}>{row.source} #{row.id} · {amount(row.charged)} net material</li>)}
        {sources.runs.map((row) => <li key={`run-${row.id}`}>Assignment #{row.id} · {row.workOrder} · {row.seconds} active seconds
          {" · "}{row.rateRevision == null ? "Base rates" : `Rate revision #${row.rateRevision}`} · {amount(row.labourRate)} labour and {amount(row.machineRate)} machine per hour</li>)}
        {sources.expenses.map((row) => <li key={`expense-${row.id}`}>Expense #{row.id} · {row.date} · {amount(row.amount)}
          {row.reversedId ? ` · Reverses #${row.reversedId}` : ` · ${row.reference}`}</li>)}
      </ul>
    </details>
    <p>Material charges include cutting loss and scrap and credit reusable remnants. Planned expenses with no ledger entry and unfinished production leave the direct-cost variance pending. Contribution excludes factory overhead.</p>
  </div>;
}
