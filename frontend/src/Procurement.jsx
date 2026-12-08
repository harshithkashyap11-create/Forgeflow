import React, { useEffect, useState } from "react";

export default function Procurement({ request, auth, Field, Form, currency }) {
  const [workspace, setWorkspace] = useState(null);
  const [supplier, setSupplier] = useState("");
  const [linkedOrder, setLinkedOrder] = useState("");
  const [shortages, setShortages] = useState(null);
  const [lines, setLines] = useState([]);
  const [history, setHistory] = useState({});
  const [message, setMessage] = useState(null);
  const [busy, setBusy] = useState(false);
  const money = new Intl.NumberFormat("en-IN", { style: "currency", currency });
  const canReceive = auth.factoryManager || auth.department === "Inventory";
  const canApprove = auth.factoryManager || (auth.canProcure && auth.role === "MANAGER");

  async function load() {
    setWorkspace(await request("/factory/procurement"));
  }
  useEffect(() => { load().catch((error) => setMessage({ error: error.message })); }, []);

  async function run(work, message) {
    setBusy(true);
    setMessage(null);
    try {
      const result = await work();
      if (message) setMessage({ notice: message });
      return result;
    } catch (failure) {
      setMessage({ error: failure.message });
      return null;
    } finally {
      setBusy(false);
    }
  }

  function post(path, payload, notice) {
    return run(async () => {
      const result = await request(`/factory${path}`, { method: "POST", body: JSON.stringify(payload) });
      await load();
      return result;
    }, notice);
  }

  const suppliers = workspace?.suppliers ?? [];
  const selectedSupplier = Number(supplier || suppliers[0]?.id);
  const activeSpecs = workspace?.specifications.filter((option) => option.supplierId === selectedSupplier) ?? [];
  const supplierOptions = suppliers.map((entry) => [entry.id, entry.name]);

  return <>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {auth.canProcure && <section className="form-panel factory-panel">
      <h2>Suppliers</h2>
      <Form label="Add supplier" busy={busy} onSave={(data) => post("/suppliers", data, "Supplier added.")}>
        <Field label="Supplier name" name="name" maxLength="100" />
        <Field label="Contact name" name="contact" maxLength="100" />
        <Field label="Contact details" name="details" maxLength="250" />
      </Form>
      {suppliers.length > 0 && <>
        <ul className="factory-list">{suppliers.map((entry) => <li key={entry.id}>{entry.name} · {entry.contact} · {entry.details}</li>)}</ul>
        <Form label="Add supplier specification" busy={busy} onSave={(v) => post(`/suppliers/${v.supplier}/specifications`,
          { material: v.material, grade: v.grade, profile: v.profile, unitCost: v.unitCost, lengthMm: Number(v.lengthMm) }, "Supplier specification added.")}>
          <Field label="Supplier for specification" name="supplier" options={supplierOptions} />
          <Field label="Material code" name="material" maxLength="40" />
          <Field label="Grade" name="grade" maxLength="40" />
          <Field label="Profile" name="profile" maxLength="60" />
          <Field label="Supplier stock length (mm)" name="lengthMm" type="number" min="1" max="1000000" />
          <Field label="Cost per stock unit" name="unitCost" type="number" min="0" step="0.01" />
        </Form>
      </>}
    </section>}
    {auth.canProcure && suppliers.length > 0 && <section className="form-panel factory-panel">
      <h2>Purchase request</h2>
      <div className="factory-fields">
        <label className="field">Purchase supplier<select className="form-select" value={selectedSupplier} onChange={(event) => {
          setSupplier(event.target.value); setLines([]); setShortages(null);
        }}>{supplierOptions.map(([id, label]) => <option key={id} value={id}>{label}</option>)}</select></label>
        <label className="field">Product enquiry or order<select className="form-select" aria-label="Product enquiry or order" value={linkedOrder} onChange={(event) => {
          setLinkedOrder(event.target.value); setShortages(null);
        }}>
          <option value="">General stock purchase</option>
          {workspace.productOrderIds.map((id) => <option key={id} value={id}>Order #{id}</option>)}
        </select></label>
      </div>
      {linkedOrder && <Form label="Check compatible stock" busy={busy} onSave={({ kerfMm }) => run(async () => {
        const results = await request(`/factory/procurement/shortages/${linkedOrder}?supplierId=${selectedSupplier}&kerfMm=${kerfMm}`);
        setShortages(results);
        setLines(results.filter((row) => row.units > 0).map((row) => ({ specId: row.specId, units: row.units })));
      })}>
        <Field label="Saw kerf (mm)" name="kerfMm" type="number" min="0" max="999999" value="3" />
      </Form>}
      {shortages && (shortages.length === 0 ? <p>Unreserved compatible stock can satisfy this order.</p> :
        <div>
          <p>Current compatible stock did not pass the packing check. Suggested replenishment follows.</p>
          <ul className="factory-list">{shortages.map((row) => <li key={`${row.material}/${row.grade}/${row.profile}`}>
            {row.material} · {row.grade} · {row.profile}
            {row.units != null && ` · ${row.units} × ${row.stockLengthMm} mm`} · {row.finding}
          </li>)}</ul>
        </div>)}
      {activeSpecs.length > 0 && <form onSubmit={(event) => {
        event.preventDefault();
        const date = new FormData(event.currentTarget).get("expectedDate");
        post("/purchases", { supplierId: selectedSupplier, expectedDate: date, sourceOrder: linkedOrder ? Number(linkedOrder) : null,
          lines: lines.map((line) => ({ specId: Number(line.specId), units: Number(line.units) })) }, "Purchase request saved.");
      }}>
        {lines.map((line, i) => <fieldset key={i} className="factory-fields">
          <legend>Purchase line {i + 1}</legend>
          <label className="field">Supplier material specification<select className="form-select" value={line.specId}
            onChange={(event) => setLines(lines.map((item, n) => n === i ? { ...item, specId: event.target.value } : item))}>
            {activeSpecs.map((spec) => <option key={spec.id} value={spec.id}>
              {spec.material} · {spec.grade} · {spec.profile} · {spec.lengthMm} mm · {money.format(spec.unitCost)}
            </option>)}
          </select></label>
          <label className="field">Units<input className="form-control" type="number" min="1" max="10000" required
            value={line.units} onChange={(event) => setLines(lines.map((item, n) => n === i ? { ...item, units: event.target.value } : item))} /></label>
          <button className="btn secondary-btn" type="button" onClick={() => setLines(lines.filter((_, n) => n !== i))}>Remove line</button>
        </fieldset>)}
        <button className="btn secondary-btn" type="button" disabled={lines.length >= Math.min(activeSpecs.length, 50)}
          onClick={() => {
            const unused = activeSpecs.find((spec) => lines.every((line) => Number(line.specId) !== spec.id));
            if (unused) setLines([...lines, { specId: unused.id, units: 1 }]);
          }}>Add purchase line</button>
        <Field label="Expected delivery date" name="expectedDate" type="date" />
        <button className="btn primary-btn" disabled={busy || lines.length === 0}>Request purchase</button>
      </form>}
    </section>}
    <section className="form-panel factory-panel">
      <h2>Purchase history and deliveries</h2>
      {workspace?.purchases.length === 0 && <p>No purchases recorded.</p>}
      {workspace?.purchases.map((purchase) => <section key={purchase.id} className="factory-panel">
        <h3>Purchase #{purchase.id} · {suppliers.find((entry) => entry.id === purchase.supplierId)?.name}</h3>
        <p>{purchase.status.toLowerCase()} · Expected {purchase.expectedDate}
          {purchase.sourceOrder && ` · Order #${purchase.sourceOrder}`}{purchase.reference && ` · ${purchase.reference}`}</p>
        {canApprove && purchase.status === "REQUESTED" && <button type="button" className="btn primary-btn" disabled={busy}
          onClick={() => post(`/purchases/${purchase.id}/approve`, {}, "Purchase approved.")}>Approve purchase</button>}
        {auth.canProcure && purchase.status === "APPROVED" && <Form label="Place purchase order" busy={busy}
          onSave={(v) => post(`/purchases/${purchase.id}/place`, v, "Purchase order placed.")}>
          <Field label="Supplier purchase reference" name="reference" maxLength="100" />
        </Form>}
        {auth.canProcure && ["REQUESTED", "APPROVED", "ORDERED"].includes(purchase.status) &&
          <button type="button" className="btn secondary-btn" disabled={busy}
            onClick={() => post(`/purchases/${purchase.id}/cancel`, {}, "Purchase cancelled.")}>Cancel purchase</button>}
        {purchase.lines.map((line) => <div key={line.id}>
          <p>{line.material} · {line.grade} · {line.profile} · {line.lengthMm} mm · {line.accepted} of {line.units} accepted</p>
          <button type="button" className="btn secondary-btn" disabled={busy} onClick={() => run(async () => {
            const rows = await request(`/factory/purchase-lines/${line.id}/receipts`);
            setHistory((previous) => ({ ...previous, [line.id]: rows }));
          })}>Show line receipts</button>
          {history[line.id] && <ul className="factory-list">{history[line.id].map((receipt) => <li key={receipt.operationReference}>
            Lot {receipt.supplierLot} · {receipt.accepted} accepted · {receipt.rejected} rejected · {receipt.notes}
            {receipt.firstStockId && ` · First stock #${receipt.firstStockId}`}
          </li>)}</ul>}
          {canReceive && <DeliveryForm Field={Field} Form={Form} busy={busy} line={line} auth={auth}
            receiving={["ORDERED", "PARTIAL"].includes(purchase.status)} run={run}
            send={(payload) => request(`/factory/purchase-lines/${line.id}/receipts`, { method: "POST", body: JSON.stringify(payload) })}
            load={load} />}
        </div>)}
      </section>)}
    </section>
  </>;
}

function DeliveryForm({ Field, Form, busy, line, auth, receiving, run, send, load }) {
  const key = `forgeflow.pendingPurchaseReceipt.${auth.username}.${line.id}`;
  const [pending, setPending] = useState(() => {
    try {
      return JSON.parse(localStorage.getItem(key));
    } catch {
      return null;
    }
  });
  function deliver(fields) {
    return run(async () => {
      const reserve = () => {
        const previous = JSON.parse(localStorage.getItem(key));
        if (previous) return previous;
        if (!fields) throw new Error("The delivery receipt was already acknowledged.");
        const payload = { ...fields, accepted: Number(fields.accepted), rejected: Number(fields.rejected), operationReference: crypto.randomUUID() };
        localStorage.setItem(key, JSON.stringify(payload));
        return payload;
      };
      const payload = navigator.locks ? await navigator.locks.request(key, reserve) : reserve();
      setPending(payload);
      const clear = () => {
        if (JSON.parse(localStorage.getItem(key))?.operationReference === payload.operationReference) localStorage.removeItem(key);
        setPending(null);
      };
      let receipt;
      try {
        receipt = await send(payload);
      } catch (error) {
        if (error.status === 400) clear();
        throw error;
      }
      if (receipt.operationReference !== payload.operationReference) throw new Error("Receipt confirmation was incomplete. Retry the delivery.");
      clear();
      await load();
      return receipt;
    }, "Delivery recorded.");
  }

  if (pending) return <button type="button" className="btn secondary-btn" disabled={busy} onClick={() => deliver(null)}>
    Retry pending delivery for lot {pending.supplierLot}
  </button>;
  if (!receiving || line.accepted === line.units) return null;
  return <Form label="Record inspected delivery" busy={busy} onSave={deliver}>
    <Field label="Supplier lot reference" name="supplierLot" maxLength="100" />
    <Field label="Accepted units" name="accepted" type="number" min="0" max={Math.min(200, line.units - line.accepted)} />
    <Field label="Rejected units" name="rejected" type="number" min="0" max={Math.min(200, line.units - line.accepted)} value="0" />
    <Field label="Inspection notes" name="notes" maxLength="250" />
    <Field label="Stock location" name="location" maxLength="100" optional />
  </Form>;
}
