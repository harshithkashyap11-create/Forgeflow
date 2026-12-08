import React, { useState } from "react";

export default function FulfilmentPanel({ request, orderId, auth, Field, Form, refreshOrders, readOnly }) {
  const [data, setData] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const canDispatch = !readOnly && (auth.factoryManager || auth.department === "Dispatch");

  async function run(work, notice) {
    setPending(true);
    setMessage(null);
    try {
      const result = await work();
      setData(result);
      if (notice) setMessage({ notice });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }
  async function submit(path, fields, notice) {
    return run(async () => {
      const updated = await request(`/factory/orders/${orderId}${path}`, { method: "POST", body: JSON.stringify(fields) });
      await refreshOrders();
      return updated;
    }, notice);
  }

  return <div>
    <button type="button" className="btn secondary-btn" disabled={pending}
      onClick={() => run(() => request(`/factory/orders/${orderId}/fulfilment`))}>Show inspection and shipments</button>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {data && <>
      <p><strong>{data.qualityState.toLowerCase().replaceAll("_", " ")}</strong></p>
      <p>{data.uninspected} awaiting initial inspection · {data.accepted} accepted · {data.rejected} rejected · {data.needsRework} pending rework · {data.readyToReinspect} ready for re-inspection</p>
      <p>{data.availableToShip} available to reserve · {data.shipped} shipped · {data.delivered} delivered · {data.ordered - data.delivered} still due</p>
      {!readOnly && auth.canInspect && data.criteria.length > 0 && (data.uninspected > 0 || data.readyToReinspect > 0) &&
        <Form label="Record inspection quantities" busy={pending} onSave={(v) => submit("/quality", {
          ...v, criteriaId: Number(v.criteriaId), accepted: Number(v.accepted), rejected: Number(v.rejected), rework: Number(v.rework),
        }, "Inspection recorded.")}>
          <Field label="Inspection criterion" name="criteriaId" options={data.criteria.map((rule) => [rule.id, `${rule.label} · ${rule.instruction}`])} />
          <Field label="Inspection stage" name="kind" options={[
            ...(data.uninspected > 0 ? [["INITIAL", "Initial inspection"]] : []),
            ...(data.readyToReinspect > 0 ? [["REWORK", "Re-inspection after rework"]] : []),
          ]} />
          <Field label="Accepted quantity" name="accepted" type="number" min="0" value="0" />
          <Field label="Rejected quantity" name="rejected" type="number" min="0" value="0" />
          <Field label="Rework quantity" name="rework" type="number" min="0" value="0" />
          <Field label="Defect reason" name="defect" maxLength="100" optional />
          <Field label="Inspection notes" name="notes" maxLength="250" />
        </Form>}
      {!readOnly && (auth.canInspect || auth.canPlan) && data.needsRework > 0 && <Form label="Record rework completion" busy={pending}
        onSave={(v) => submit("/rework", { ...v, quantity: Number(v.quantity) }, "Rework completed. Units are ready for re-inspection.")}>
        <Field label="Reworked units" name="quantity" type="number" min="1" max={data.needsRework} />
        <Field label="Rework notes" name="reason" maxLength="250" />
      </Form>}
      {data.inspections.length > 0 && <ul className="factory-list">{data.inspections.map((entry) => <li key={entry.ID}>
        {entry.LABEL || "Original inspection"} · {entry.ACCEPTED_QUANTITY} accepted
        {entry.REJECTED_QUANTITY != null && ` · ${entry.REJECTED_QUANTITY} rejected · ${entry.REWORK_QUANTITY} rework`}
        {entry.DEFECT_CODE && ` · ${entry.DEFECT_CODE}`} · {entry.NOTES} · {entry.INSPECTOR}
      </li>)}</ul>}
      {canDispatch && data.availableToShip > 0 && <Form label="Reserve shipment" busy={pending}
        onSave={(v) => submit("/shipments", { ...v, quantity: Number(v.quantity) }, "Shipment reserved.")}>
        <Field label="Shipment reference" name="reference" maxLength="100" />
        <Field label="Quantity to reserve" name="quantity" type="number" min="1" max={data.availableToShip} />
      </Form>}
      {data.shipments.length > 0 && <ul className="factory-list">{data.shipments.map((shipment) => {
        const path = `/shipments/${shipment.id}`;
        return <li key={shipment.id}>{shipment.reference} · {shipment.quantity} units · {shipment.status.toLowerCase()}
          {shipment.deliveryDate && ` · Delivered ${shipment.deliveryDate}`}
          {canDispatch && shipment.status === "RESERVED" && <>
            <button className="btn secondary-btn" type="button" disabled={pending}
              onClick={() => submit(path + "/ship", {}, "Shipment released.")}>Release shipment</button>
            <Form label="Cancel reservation" busy={pending} onSave={(v) => submit(path + "/cancel", v, "Shipment reservation cancelled.")}>
              <Field label="Cancellation reason" name="reason" maxLength="250" />
            </Form>
          </>}
          {canDispatch && shipment.status === "SHIPPED" && <Form label="Confirm delivery" busy={pending}
            onSave={(v) => submit(path + "/deliver", v, "Delivery confirmed.")}>
            <Field label="Actual delivery date" name="deliveryDate" type="date" />
          </Form>}
        </li>;
      })}</ul>}
    </>}
  </div>;
}
