import React, { useEffect, useState } from "react";
import { Field } from "./FactoryWorkspace.jsx";

export default function FactoryAdministration({ request, employees, onCatalog }) {
  const [catalog, setCatalog] = useState(null);
  const [accounts, setAccounts] = useState([]);
  const [kind, setKind] = useState("departments");
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);

  async function load() {
    const [catalogData, accountData] = await Promise.all([
      request("/workforce/catalog"), request("/workforce/accounts"),
    ]);
    setCatalog(catalogData);
    onCatalog(catalogData);
    setAccounts(accountData);
  }

  useEffect(() => { load().catch((error) => setMessage({ error: error.message })); }, []);

  async function save(path, payload, method = "POST") {
    setPending(true);
    setMessage(null);
    try {
      await request("/workforce/" + path, { method, body: JSON.stringify(payload) });
      await load();
      setMessage({ success: "Factory setup saved." });
      return true;
    } catch (error) {
      setMessage({ error: error.message });
      return false;
    } finally {
      setPending(false);
    }
  }

  const formData = (form) => Object.fromEntries(new FormData(form));
  return <div className="factory-workspace">
    {message && <p className={`notice ${message.error ? "error" : "success"}`}
      role={message.error ? "alert" : "status"}>{message.error || message.success}</p>}
    <section className="form-panel factory-panel">
      <h2>Departments, skills and shifts</h2>
      {catalog && <>
        <p>Departments: {catalog.departments.join(", ")}</p>
        <p>Skills: {catalog.skills.join(", ")}</p>
        <p>Shifts: {catalog.shifts.map((s) => `${s.NAME} (${s.SHIFT_START}–${s.SHIFT_END})`).join(", ")}</p>
      </>}
      <form onSubmit={async (event) => {
        event.preventDefault();
        const form = event.currentTarget;
        if (await save("catalog/" + kind, formData(form))) form.reset();
      }}>
        <div className="factory-fields">
          <label className="field factory-field"><span>Catalog</span>
            <select className="form-select" value={kind} onChange={(event) => setKind(event.target.value)}>
              <option value="departments">Departments</option><option value="skills">Skills</option>
              <option value="shifts">Shifts</option>
            </select>
          </label>
          <Field label="Catalog name" name="name" maxLength="100" />
          {kind === "shifts" && <>
            <Field label="Shift starts" name="shiftStart" type="time" />
            <Field label="Shift ends" name="shiftEnd" type="time" />
          </>}
        </div>
        <button className="btn primary-btn" disabled={pending}>Add catalog entry</button>
      </form>
    </section>
    <section className="form-panel factory-panel">
      <h2>Shift breaks and holidays</h2>
      <p>Times use the factory zone. Calendar changes are rejected if they invalidate an active assignment.</p>
      {catalog && <>
        <form onSubmit={async (event) => {
          event.preventDefault();
          const form=event.currentTarget; const v=formData(form); const [shiftStart,shiftEnd]=v.shift.split("|");
          if (await save("calendar/breaks", {shiftStart,shiftEnd,start:v.start,end:v.end})) form.reset();
        }}>
          <div className="factory-fields">
            <Field label="Shift for break" name="shift" options={catalog.shifts.map((shift) => [`${shift.SHIFT_START}|${shift.SHIFT_END}`, `${shift.NAME} (${shift.SHIFT_START}–${shift.SHIFT_END})`])} />
            <Field label="Break starts" name="start" type="time" />
            <Field label="Break ends" name="end" type="time" />
          </div>
          <button className="btn primary-btn" disabled={pending || !catalog.shifts.length}>Add shift break</button>
        </form>
        <ul className="factory-list">{catalog.breaks.map((b) => <li key={`${b.SHIFT_START}-${b.SHIFT_END}-${b.BREAK_START}-${b.BREAK_END}`}>
          Shift {b.SHIFT_START}–{b.SHIFT_END} · break {b.BREAK_START}–{b.BREAK_END}
        </li>)}</ul>
        <form onSubmit={async (event) => {
          event.preventDefault(); const form=event.currentTarget;
          if (await save("calendar/holidays",formData(form))) form.reset();
        }}>
          <div className="factory-fields"><Field label="Holiday date" name="date" type="date" />
            <Field label="Holiday description" name="description" maxLength="100" /></div>
          <button className="btn primary-btn" disabled={pending}>Add holiday</button>
        </form>
        <ul className="factory-list">{catalog.holidays.map((h) => <li key={h.HOLIDAY_DATE}>{String(h.HOLIDAY_DATE).slice(0,10)} · {h.DESCRIPTION}</li>)}</ul>
      </>}
    </section>
    <section className="form-panel factory-panel">
      <h2>Employee accounts</h2>
      <form onSubmit={async (event) => {
        event.preventDefault();
        const form = event.currentTarget;
        const values = formData(form);
        form.elements.password.value = "";
        if (await save("accounts", { ...values, employeeId: Number(values.employeeId) })) form.reset();
      }}>
        <div className="factory-fields">
          <Field label="Employee for account" name="employeeId" options={employees.map((e) => [e.ID, e.NAME])} />
          <Field label="New username" name="username" minLength="3" maxLength="60" autoComplete="off" />
          <Field label="Initial password" name="password" type="password" minLength="12" maxLength="72" autoComplete="new-password" />
          <Field label="Role" name="role" options={[
            ["WORKER", "Worker"], ["SUPERVISOR", "Supervisor"], ["MANAGER", "Department manager"], ["EXECUTIVE", "Executive"],
          ]} />
        </div>
        <button className="btn primary-btn" disabled={pending || !employees.length}>Provision account</button>
      </form>
      <ul className="factory-list">{accounts.map((row) => <li key={row.USERNAME}>
        {row.USERNAME} · {row.NAME} · {row.ROLE} · {row.ENABLED ? "Enabled" : "Disabled"}{" "}
        {!row.FACTORY_SCOPE && <button type="button" className="btn secondary-btn" disabled={pending}
          onClick={() => save(`accounts/${encodeURIComponent(row.USERNAME)}`, { enabled: !row.ENABLED }, "PUT")}>
          {row.ENABLED ? "Disable" : "Enable"} {row.USERNAME}
        </button>}
      </li>)}</ul>
    </section>
  </div>;
}
