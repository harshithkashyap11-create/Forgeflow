import React, { useState } from "react";

const blankComponent = { code: "", material: "", grade: "", profile: "", lengthMm: "", quantity: 1, materialCostPerMeter: "" };
const blankOperation = { code: "", skill: "CUTTING", minutesPerUnit: "", dependsOn: "" };

export default function ProductCatalogue({ request, canPublish, products, refreshProducts }) {
  const [revision, setRevision] = useState(null);
  const [product, setProduct] = useState({ code: "", name: "" });
  const [components, setComponents] = useState([blankComponent]);
  const [operations, setOperations] = useState([blankOperation]);
  const [message, setMessage] = useState(null);
  const [pending, setPending] = useState(false);

  async function publish(event) {
    event.preventDefault();
    setPending(true);
    setMessage(null);
    try {
      setRevision(await request("/factory/products", {
        method: "POST",
        body: JSON.stringify({
          ...product,
          components: components.map((row) => ({ ...row, lengthMm: Number(row.lengthMm), quantity: Number(row.quantity) })),
          operations: operations.map((row) => ({
            ...row, minutesPerUnit: Number(row.minutesPerUnit), dependsOn: row.dependsOn.split(",").map((value) => value.trim()).filter(Boolean),
          })),
        }),
      }));
      await refreshProducts();
      setMessage({ notice: "Product revision published." });
    } catch (failure) {
      setMessage({ error: failure.message });
    } finally {
      setPending(false);
    }
  }

  return <>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    <section className="form-panel factory-panel">
      <h2>Products and routes</h2>
      {products.length ? <ul className="factory-list">{products.map((item) => <li key={item.id}>
        <button type="button" className="btn secondary-btn" onClick={async () => {
          try {
            setRevision(await request(`/factory/products/${item.id}`));
          } catch (failure) {
            setMessage({ error: failure.message });
          }
        }}>{item.code} · {item.name} · revision {item.revision}</button>
      </li>)}</ul> : <p>No products published.</p>}
      {revision && <>
        <h3>{revision.name} · revision {revision.revision}</h3>
        <ul className="factory-list">{revision.components.map((part) => <li key={part.code}>
          {part.code} · {part.quantity} × {part.lengthMm} mm · {part.material} · {part.grade} · {part.profile}
        </li>)}</ul>
        <ol className="factory-list">{revision.operations.map((step) => <li key={step.code}>
          {step.code} · {step.skill} · {step.minutesPerUnit} min/unit{step.dependsOn.length ? ` · after ${step.dependsOn.join(", ")}` : ""}
        </li>)}</ol>
        {canPublish && <button type="button" className="btn secondary-btn" onClick={() => {
          setProduct({ code: revision.code, name: revision.name });
          setComponents(revision.components);
          setOperations(revision.operations.map((step) => ({ ...step, dependsOn: step.dependsOn.join(", ") })));
        }}>Edit as a new revision</button>}
      </>}
    </section>

    {canPublish && <section className="form-panel factory-panel">
      <h2>Publish a product revision</h2>
      <form onSubmit={publish}>
        <div className="factory-fields">
          <label className="field">Product code<input className="form-control" value={product.code} maxLength={40} required
            onChange={(event) => setProduct({ ...product, code: event.target.value })} /></label>
          <label className="field">Product name<input className="form-control" value={product.name} maxLength={100} required
            onChange={(event) => setProduct({ ...product, name: event.target.value })} /></label>
        </div>
        <h3>Components</h3>
        {components.map((row, index) => <fieldset key={index} className="factory-fields">
          <legend>Component {index + 1}</legend>
          {[
            ["code", "Component code"], ["material", "Material code"], ["grade", "Grade"], ["profile", "Profile"],
            ["lengthMm", "Length (mm)", "number", 1, 1000000], ["quantity", "Pieces per product", "number", 1, 2000],
            ["materialCostPerMeter", "Estimated material cost per metre", "number", 0, 999999999.99, 0.01],
          ].map(([key, label, type, min, max, step]) => <label key={key} className="field">{label}
            <input className="form-control" type={type ?? "text"} required value={row[key]} min={min} max={max}
              maxLength={key === "profile" ? 60 : 40} step={step}
              onChange={(event) => setComponents(components.map((part, i) => i === index ? { ...part, [key]: event.target.value } : part))} />
          </label>)}
          {components.length > 1 && <button type="button" className="btn secondary-btn"
            onClick={() => setComponents(components.filter((_, i) => i !== index))}>Remove component {index + 1}</button>}
        </fieldset>)}
        <button type="button" className="btn secondary-btn" disabled={components.length === 100}
          onClick={() => setComponents([...components, blankComponent])}>Add component</button>
        <h3>Manufacturing operations</h3>
        <p>Include at least one CUTTING operation. Use only cutting predecessors for cutting operations. Downstream operations wait for the batch's cutting and material reconciliation.</p>
        {operations.map((row, index) => <fieldset key={index} className="factory-fields">
          <legend>Operation {index + 1}</legend>
          {[
            ["code", "Operation code"], ["skill", "Required skill"],
            ["minutesPerUnit", "Minutes per product", "number"], ["dependsOn", "Predecessor codes, separated by commas"],
          ].map(([key, label, type]) => <label key={key} className="field">{label}
            <input className="form-control" type={type ?? "text"} min={1} max={1440} value={row[key]}
              required={key !== "dependsOn"}
              onChange={(event) => setOperations(operations.map((op, i) => i === index ? { ...op, [key]: event.target.value } : op))} />
          </label>)}
          {operations.length > 1 && <button type="button" className="btn secondary-btn"
            onClick={() => setOperations(operations.filter((_, i) => i !== index))}>Remove operation {index + 1}</button>}
        </fieldset>)}
        <button type="button" className="btn secondary-btn" disabled={operations.length === 100}
          onClick={() => setOperations([...operations, blankOperation])}>Add operation</button>
        <button className="btn primary-btn" disabled={pending}>Publish revision</button>
      </form>
    </section>}
  </>;
}
