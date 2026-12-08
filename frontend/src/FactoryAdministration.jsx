import React, { useEffect, useState } from "react";
import { Field } from "./FactoryWorkspace.jsx";

export default function FactoryAdministration({ request, employees, onCatalog, leave, onResources }) {
  const [catalog, setCatalog] = useState(null);
  const [profile, setProfile] = useState(null);
  const [accounts, setAccounts] = useState([]);
  const [responsibilities, setResponsibilities] = useState([]);
  const [kind, setKind] = useState("departments");
  const [history, setHistory] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);

  async function load() {
    const [catalogData, accountData, profileData, grants] = await Promise.all([
      request("/workforce/catalog"), request("/workforce/accounts"), request("/workforce/profile"),
      request("/workforce/accounts/responsibilities"),
    ]);
    setCatalog(catalogData);
    onCatalog(catalogData);
    setAccounts(accountData);
    setProfile(profileData);
    setResponsibilities(grants);
  }

  useEffect(() => { load().catch((error) => setMessage({ error: error.message })); }, []);

  async function save(path, payload, method = "POST") {
    setPending(true);
    setMessage(null);
    try {
      await request("/workforce/" + path, { method, body: JSON.stringify(payload ?? {}) });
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

  const departmentResponsibilities = {
    Quality: [["QUALITY_INSPECTOR", "Quality inspector"]],
    Finance: [["FINANCE_CLERK", "Finance clerk"], ["FINANCE_MANAGER", "Finance manager"]],
    Procurement: [["PROCUREMENT_CLERK", "Procurement clerk"]],
    Sales: [["SALES_MANAGER", "Sales manager"]],
  };
  const formData = (form) => Object.fromEntries(new FormData(form));
  return <div className="factory-workspace">
    {message && <p className={`notice ${message.error ? "error" : "success"}`}
      role={message.error ? "alert" : "status"}>{message.error || message.success}</p>}
    {profile && <section className="form-panel factory-panel">
      <h2>Factory profile</h2>
      <p>Factory time {profile.zone}. {profile.committedAssignments} protected or scheduled assignments.</p>
      {profile.missing.length > 0 && <p>Setup needed for {profile.missing.join(", ")}.</p>}
      <form key={profile.current?.revision} onSubmit={(event) => {
        event.preventDefault();
        save("profile", formData(event.currentTarget), "PUT");
      }}>
        <div className="factory-fields">
          <Field label="Factory name" name="name" value={profile.current?.name} maxLength="100" />
          <Field label="Address" name="address" value={profile.current?.address} maxLength="250" />
          <Field label="Currency code" name="currency" value={profile.current?.currency ?? "INR"} minLength="3" maxLength="3" />
          <Field label="Hourly labour rate" name="labourRate" type="number" min="0" step="0.01" value={profile.current?.labourRate ?? 600} />
          <Field label="Hourly machine rate" name="machineRate" type="number" min="0" step="0.01" value={profile.current?.machineRate ?? 0} />
          <Field label="Minimum reusable remnant (mm)" name="remnantMinMm" type="number" min="1" max="1000000" value={profile.current?.remnantMinMm ?? 1} />
          <Field label="Sales manager approval limit" name="salesApprovalLimit" type="number" min="0" step="0.01" value={profile.current?.salesApprovalLimit ?? 0} />
          <Field label="Procurement manager approval limit" name="purchaseApprovalLimit" type="number" min="0" step="0.01" value={profile.current?.purchaseApprovalLimit ?? 0} />
          <Field label="Default operation duration (minutes)" name="defaultOperationMinutes" type="number" min="1" max="1440" value={profile.current?.defaultOperationMinutes ?? 60} />
          <Field label="Operating status" name="status" value={profile.current?.status ?? "ACTIVE"}
            options={[["ACTIVE", "Active"], ["ON_HOLD", "On hold for new work"]]} />
        </div>
        <button className="btn primary-btn" disabled={pending}>Save factory profile</button>
      </form>
      {profile.history.length > 0 && <details>
        <summary>Profile history</summary>
        <ul className="factory-list">{profile.history.map((revision) => <li key={revision.revision}>
          {revision.name} · {revision.address} · {revision.currency} · {revision.status === "ACTIVE" ? "Active" : "On hold"} · Labour {revision.labourRate}/h · Machine {revision.machineRate}/h · {revision.actor}
          {" · "}{new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "long", timeZone: profile.zone }).format(revision.effectiveEpoch * 1000)}
        </li>)}</ul>
      </details>}
    </section>}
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
            <select className="form-select" aria-label="Catalog" value={kind} onChange={(event) => setKind(event.target.value)}>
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
      <h2>Employee leave and work history</h2>
      <form onSubmit={async (event) => {
        event.preventDefault();
        const form = event.currentTarget;
        const { employee, date, reason } = formData(form);
        if (await save(`employees/${employee}/leave`, { date, reason })) {
          form.reset();
          await onResources();
        }
      }}>
        <div className="factory-fields">
          <Field label="Employee taking leave" name="employee" options={employees.map((row) => [row.ID, row.NAME])} />
          <Field label="Leave date" name="date" type="date" />
          <Field label="Reason for leave" name="reason" maxLength="250" />
        </div>
        <button className="btn primary-btn" disabled={pending || employees.length === 0}>Record leave</button>
      </form>
      <ul className="factory-list">{leave.map((item) => {
        const date = String(item.LEAVE_DATE).slice(0, 10);
        const employee = employees.find((row) => row.ID === item.EMPLOYEE_ID);
        return <li key={`${item.EMPLOYEE_ID}/${date}`}>
          {employee?.NAME ?? item.EMPLOYEE_ID} · {date} · {item.REASON}{" "}
          <button type="button" className="btn secondary-btn" disabled={pending} onClick={async () => {
            if (await save(`employees/${item.EMPLOYEE_ID}/leave/${date}`, null, "DELETE")) await onResources();
          }}>Revoke leave on {date}</button>
        </li>;
      })}</ul>
      <form onSubmit={async (event) => {
        event.preventDefault();
        const { employee } = formData(event.currentTarget);
        setMessage(null);
        try {
          setHistory(await request(`/workforce/employees/${employee}/history`));
        } catch (error) {
          setMessage({ error: error.message });
        }
      }}>
        <Field label="Employee for work history" name="employee" options={employees.map((row) => [row.ID, row.NAME])} />
        <button className="btn secondary-btn" disabled={employees.length === 0}>Show work history</button>
      </form>
      {history && (history.length ? <ul className="factory-list">{history.map((job) => <li key={job.ID}>
        {job.WORK_ORDER} · {job.STATUS.toLowerCase().replaceAll("_", " ")} · {String(job.SCHEDULED_START).replace("T", " ")}
        {job.ACTIVE_SECONDS != null && ` · ${job.ACTIVE_SECONDS} active seconds`}
      </li>)}</ul> : <p>No assignments recorded for this employee.</p>)}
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
        {row.USERNAME} · {row.NAME} · {row.DEPARTMENT} · {row.ROLE} · {row.ENABLED ? "Enabled" : "Disabled"}{" "}
        {!row.FACTORY_SCOPE && <button type="button" className="btn secondary-btn" disabled={pending}
          onClick={() => save(`accounts/${encodeURIComponent(row.USERNAME)}`, { enabled: !row.ENABLED }, "PUT")}>
          {row.ENABLED ? "Disable" : "Enable"} {row.USERNAME}
        </button>}
        {!row.FACTORY_SCOPE && row.ROLE !== "EXECUTIVE" && departmentResponsibilities[row.DEPARTMENT] &&
          <details><summary>Responsibilities for {row.USERNAME}</summary>
            <form onSubmit={(event) => {
              event.preventDefault();
              const selected = new FormData(event.currentTarget).getAll("responsibility");
              save(`accounts/${encodeURIComponent(row.USERNAME)}/responsibilities`, { responsibilities: selected }, "PUT");
            }}>
              {departmentResponsibilities[row.DEPARTMENT].map(([value, label]) => <label className="field" key={value}>
                <input type="checkbox" name="responsibility" value={value}
                  defaultChecked={responsibilities.some((grant) => grant.USERNAME === row.USERNAME && grant.RESPONSIBILITY === value)} />
                {label}
              </label>)}
              <button className="btn secondary-btn" disabled={pending}>Save responsibilities</button>
            </form>
          </details>}
      </li>)}</ul>
    </section>
  </div>;
}
