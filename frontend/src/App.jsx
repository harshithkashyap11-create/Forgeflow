import React, { useEffect, useRef, useState } from "react";

import FactoryWorkspace from "./FactoryWorkspace.jsx";
import FactoryAdministration from "./FactoryAdministration.jsx";

const API = "/api/v1";
const formatDate = (value) =>
  value
    ? new Date(`${value}T12:00:00`).toLocaleDateString("en-GB", {
        weekday: "long",
        day: "numeric",
        month: "long",
        year: "numeric",
      })
    : "";
function time(value) {
  const clock = value?.slice(11, 19);
  return clock?.length === 8 && clock.endsWith(":00")
    ? clock.slice(0, 5)
    : clock || "—";
}
const dateTime = (date, timeValue) =>
  `${date}T${timeValue.length === 5 ? `${timeValue}:00` : timeValue}`;
const mm = (value) => Number(value || 0).toLocaleString("en-GB");

function Mark() {
  return (
    <div className="brand">
      <span className="brand-mark" aria-hidden="true">
        F<span>.</span>
      </span>
      <span>
        <strong>FORGEFLOW</strong>
        <small>FACTORY OPERATIONS</small>
      </span>
    </div>
  );
}

function App() {
  const [auth, setAuth] = useState(null);
  const [loginError, setLoginError] = useState("");
  const [busy, setBusy] = useState(false);
  const [page, setPage] = useState("factory");
  const [starting, setStarting] = useState(true);
  const [demo, setDemo] = useState(false);
  const [signOutError, setSignOutError] = useState("");
  const canPlan = auth?.canPlan;

  async function sessionOptions() {
    const response = await fetch(`${API}/session/csrf`);
    if (!response.ok) throw new Error("Could not reach the sign-in service.");
    const options = await response.json();
    setDemo(options.demo);
    return options;
  }

  useEffect(() => {
    let active = true;
    async function restoreSession() {
      try {
        const response = await fetch(`${API}/session`);
        if (response.ok) {
          const session = await response.json();
          if (active) setAuth(session);
        } else if (active) {
          await sessionOptions();
        }
      } catch (error) {
        if (active) setLoginError(error.message);
      } finally {
        if (active) setStarting(false);
      }
    }
    restoreSession();
    return () => { active = false; };
  }, []);

  async function signIn(username, password) {
    setBusy(true);
    setLoginError("");
    try {
      const { csrfToken } = await sessionOptions();
      const response = await fetch(`${API}/session/login`, {
        method: "POST",
        headers: { "X-CSRF-TOKEN": csrfToken },
        body: new URLSearchParams({ username, password }),
      });
      if (response.status === 401) throw new Error("Incorrect username or password.");
      if (!response.ok) throw new Error("Could not start a session.");
      const profile = await fetch(`${API}/session`);
      if (!profile.ok) throw new Error("Could not read the session. Enable site cookies and try again.");
      setAuth(await profile.json());
      setPage("factory");
    } catch (error) {
      setLoginError(error.message || "Could not connect to the server.");
    } finally {
      setBusy(false);
    }
  }

  async function signOut() {
    setSignOutError("");
    try {
      const { csrfToken } = await sessionOptions();
      const response = await fetch(`${API}/session/logout`, {
        method: "POST", headers: { "X-CSRF-TOKEN": csrfToken },
      });
      if (!response.ok && response.status !== 401) throw new Error("Sign-out could not be confirmed. Try again.");
      setAuth(null);
    } catch (error) {
      setSignOutError(error.message);
    }
  }

  async function request(path, options = {}) {
    const headers = {
      ...(options.body
        ? { "Content-Type": "application/json", "X-CSRF-TOKEN": auth.csrfToken }
        : {}),
      ...options.headers,
    };
    const response = await fetch(`${API}${path}`, {
      ...options,
      headers,
      credentials: "same-origin",
    });
    let data;
    try {
      data = await response.json();
    } catch {
      data = {};
    }
    if (!response.ok) {
      const error = new Error(
        data.message ||
          (response.status === 401
            ? "Your session is no longer authenticated. Sign in again."
            : response.status === 403
              ? "You do not have permission for this action."
              : "The request could not be completed."),
      );
      error.data = data;
      error.status = response.status;
      if (response.status === 401) {
        setAuth(null);
        setLoginError(error.message);
        sessionOptions().catch(() => {});
      }
      throw error;
    }
    return data;
  }
  if (starting) return <main className="content"><p role="status">Loading workspace…</p></main>;
  if (!auth) return <Login signIn={signIn} error={loginError} busy={busy} demo={demo} />;
  return (
    <div className="shell">
      <aside className="sidebar">
        <Mark />
        <div className="sidebar-label">WORKSPACE</div>
          <nav aria-label="Main navigation">
            <button className={page === "factory" ? "nav-item active" : "nav-item"}
              aria-current={page === "factory" ? "page" : undefined} onClick={() => setPage("factory")}>Factory journey</button>
            {canPlan && <>
            <button
              className={
                page === "assignments" ? "nav-item active" : "nav-item"
              }
              aria-current={page === "assignments" ? "page" : undefined}
              onClick={() => setPage("assignments")}
            >
              <span className="nav-icon">▦</span>
              <span>Assignments</span>
              <span className="nav-arrow">↗</span>
            </button>
            <button
              className={page === "cutting" ? "nav-item active" : "nav-item"}
              aria-current={page === "cutting" ? "page" : undefined}
              onClick={() => setPage("cutting")}
            >
              <span className="nav-icon">⌁</span>
              <span>Cutting planner</span>
              <span className="nav-arrow">↗</span>
            </button>
            </>}
            {auth.factoryManager && <button className={page === "workforce" ? "nav-item active" : "nav-item"} onClick={() => setPage("workforce")}>Factory setup</button>}
          </nav>
        <div className="sidebar-bottom">
          <div className="factory-status">
            <span className="status-dot" /> SINGLE FACTORY
            <br />
            <strong>Production workspace</strong>
          </div>
          <div className="sidebar-user">
            <span className="avatar">
              {auth.username?.slice(0, 1).toUpperCase()}
            </span>
            <span>
              <strong>{auth.username}</strong>
              <small>{auth.role}</small>
            </span>
            <button onClick={signOut}>Sign out</button>
          </div>
          {signOutError && <p role="alert">{signOutError}</p>}
        </div>
      </aside>
      <main className="main">
        <header className="topbar">
          <span>
            FORGEFLOW <span className="slash">/</span>{" "}
            {{factory: "FACTORY JOURNEY", workforce: "FACTORY SETUP", assignments: "ASSIGNMENTS", cutting: "CUTTING PLANNER"}[page]}
          </span>
          <span className="top-right">
            <span className="status-dot" /> PRODUCTION PLANNING
          </span>
        </header>
        {page === "factory" ? (
          <FactoryWorkspace auth={auth} request={request} />
        ) : page === "workforce" && auth.factoryManager ? (
          <Workforce request={request} />
        ) : page === "assignments" ? (
          <Assignments request={request} />
        ) : (
          <Cutting request={request} />
        )}
      </main>
    </div>
  );
}

function Login({ signIn, error, busy, demo }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  return (
    <div className="login-page">
      <div className="login-top">
        <Mark />
      </div>
      <div className="login-grid">
        <div className="login-intro">
          <div className="eyebrow light">
            ONE FACTORY. ONE CONNECTED WORKSPACE.
          </div>
          <h1>
            Production
            <br />
            <em>planning.</em>
          </h1>
        </div>
        <form
          className="login-form"
          onSubmit={(e) => {
            e.preventDefault();
            signIn(username, password);
          }}
        >
          <div className="eyebrow">WELCOME TO FORGEFLOW</div>
          <h2>Sign in to your workspace.</h2>
          <p>Use your factory account to continue.</p>
          <label htmlFor="username">Username</label>
          <input
            className="form-control"
            id="username"
            autoComplete="username"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            required
          />
          <label htmlFor="password">Password</label>
          <input
            className="form-control"
            id="password"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
          />
          {error && (
            <div className="notice error" role="alert">
              {error}
            </div>
          )}
          <button className="btn primary-btn w-100" disabled={busy}>
            {busy ? "Signing in…" : "Sign in"} <span aria-hidden="true">→</span>
          </button>
          {demo && <><button
            type="button"
            className="demo-button"
            disabled={busy}
            onClick={() => signIn("manager", "forgeflow-demo")}
          >
            Open demo as manager <span aria-hidden="true">↗</span>
          </button>
          <small>This demo uses fictional data.</small></>}
        </form>
      </div>
    </div>
  );
}

function Assignments({ request }) {
  const [options, setOptions] = useState(null);
  const [assignments, setAssignments] = useState([]);
  const [date, setDate] = useState("2027-01-12");
  const [form, setForm] = useState({
    workOrder: "CUT-1048",
    employeeId: "",
    machineId: "",
    start: "11:00",
    end: "13:00",
  });
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(true);
  const [pending, setPending] = useState(false);
  useEffect(() => {
    let mounted = true;
    (async () => {
      try {
        const [opts, rows] = await Promise.all([
          request("/assignments/options"),
          request("/assignments"),
        ]);
        if (!mounted) return;
        setOptions(opts);
        setAssignments(rows);
        setDate(opts.demoDate || "2027-01-12");
        setForm((f) => ({
          ...f,
          employeeId: String(
            opts.employees.find((e) => e.name.toLowerCase().includes("ravi"))
              ?.id ||
              opts.employees[0]?.id ||
              "",
          ),
          machineId: String(opts.machines[0]?.id || ""),
          workOrder:
            opts.workOrders.find((o) => o.code === "CUT-1048")?.code ||
            opts.workOrders[0]?.code ||
            "",
        }));
      } catch (error) {
        if (mounted) setResult({ kind: "error", message: error.message });
      } finally {
        if (mounted) setLoading(false);
      }
    })();
    return () => {
      mounted = false;
    };
  }, []);
  const employee = options?.employees.find(
    (e) => String(e.id) === String(form.employeeId),
  );
  const dayRows = assignments
    .filter(
      (a) =>
        String(a.employeeId) === String(form.employeeId) &&
        a.scheduledStart?.slice(0, 10) === date,
    )
    .sort((a, b) => a.scheduledStart.localeCompare(b.scheduledStart));
  const update = (key, value) => {
    setForm({ ...form, [key]: value });
    setResult(null);
  };
  async function submit(check) {
    setPending(true);
    setResult(null);
    try {
      const payload = {
        workOrder: form.workOrder,
        employeeId: Number(form.employeeId),
        machineId: Number(form.machineId),
        scheduledStart: dateTime(date, form.start),
        scheduledEnd: dateTime(date, form.end),
      };
      const data = await request(
        check ? "/assignments/check-conflicts" : "/assignments",
        { method: "POST", body: JSON.stringify(payload) },
      );
      setResult({
        kind: "success",
        message: check
          ? "This time is currently available."
          : "Assignment confirmed.",
        data,
        check,
      });
      if (!check) {
        const workOrders = options.workOrders.filter(
          ({ code }) => code !== data.workOrder,
        );
        setOptions({ ...options, workOrders });
        setForm((current) => ({
          ...current,
          workOrder: workOrders[0]?.code || "",
        }));
        setAssignments((current) => [...current, data]);
      }
    } catch (error) {
      setResult({ kind: "error", message: error.message, data: error.data });
    } finally {
      setPending(false);
    }
  }
  const suggested = result?.data?.suggestedStart;
  const conflictItems = (result?.data?.conflicts || [])
    .map((c) =>
      typeof c === "string"
        ? c
        : c.workOrder
          ? `${c.workOrder}${c.scheduledStart ? ` · ${time(c.scheduledStart)}–${time(c.scheduledEnd)}` : ""}`
          : c.message || "Existing assignment",
    )
    .filter((text) => text && text !== result?.message);
  return (
    <div className="content">
      <div className="page-heading">
        <div>
          <div className="eyebrow">PRODUCTION / RESOURCE PLANNING</div>
          <h1>
            Assignments<span className="heading-period">.</span>
          </h1>
          <p>Schedule employees and machines in local factory time.</p>
        </div>
      </div>
      <div className="section-line">
        <span>DAILY SCHEDULE</span>
        <span>EMPLOYEE AVAILABILITY &nbsp; / &nbsp; LOCAL FACTORY TIME</span>
      </div>
      <div className="assignment-layout">
        <section className="schedule-panel" aria-labelledby="schedule-heading">
          <div className="panel-heading">
            <div>
              <div className="eyebrow">SCHEDULE / DAY VIEW</div>
              <h2 id="schedule-heading">The production day</h2>
              <p>{formatDate(date)}</p>
            </div>
            <div className="date-field">
              <label htmlFor="schedule-date">SELECT DATE</label>
              <input
                id="schedule-date"
                form="assignment-form"
                disabled={pending}
                type="date"
                required
                className="form-control"
                value={date}
                onChange={(e) => {
                  setDate(e.target.value);
                  setResult(null);
                }}
              />
            </div>
          </div>
          <div className="employee-strip">
            <div>
              <span className="employee-avatar">
                {employee?.name?.slice(0, 1) || "—"}
              </span>
              <span>
                <strong>{employee?.name || "Select an employee"}</strong>
                <small>{employee?.department || "Production"} department</small>
              </span>
            </div>
            <div className="shift">
              <span>SHIFT</span>
              <strong>
                {employee
                  ? `${employee.shiftStart?.slice(0, 5)} – ${employee.shiftEnd?.slice(0, 5)}`
                  : "—"}
              </strong>
            </div>
          </div>
          <div className="timeline-head">
            <span>TIME</span>
            <span>CONFIRMED WORK</span>
            <span>STATUS</span>
          </div>
          {loading ? (
            <p className="empty-state">Loading schedule…</p>
          ) : dayRows.length ? (
            <div className="schedule-list">
              {dayRows.map((a) => {
                const machineName = options?.machines?.find(
                  (m) => String(m.id) === String(a.machineId),
                )?.name;
                return (
                  <div className="schedule-row" key={a.id}>
                    <div className="schedule-time">
                      <strong>{time(a.scheduledStart)}</strong>
                      <span>{time(a.scheduledEnd)}</span>
                    </div>
                    <div className="job-block">
                      <span className="job-line" />
                      <div>
                        <strong>{a.workOrder}</strong>
                        <small>{machineName || "Assigned production work"}</small>
                      </div>
                    </div>
                    <span className="confirmed">
                      <span /> CONFIRMED
                    </span>
                  </div>
                );
              })}
            </div>
          ) : (
            <div className="empty-state">
              <strong>No assignments for this day.</strong>
              <br />
              Confirmed work will appear here.
            </div>
          )}
          <div className="schedule-foot">
            <span>
              <b>{String(dayRows.length).padStart(2, "0")}</b> CONFIRMED{" "}
              {dayRows.length === 1 ? "ASSIGNMENT" : "ASSIGNMENTS"}
            </span>
          </div>
          <div className="info-note">
            <span>i</span>
            <p>
              Availability can change. Every assignment is checked again when
              confirmed.
            </p>
          </div>
        </section>
        <section className="form-panel" aria-labelledby="new-assignment">
          <div className="panel-heading compact">
            <div>
              <div className="eyebrow">CREATE / ASSIGNMENT</div>
              <h2 id="new-assignment">Plan a job</h2>
              <p>Assign work to an employee and machine.</p>
            </div>
          </div>
          <form
            id="assignment-form"
            onSubmit={(e) => {
              e.preventDefault();
              submit(true);
            }}
          >
            <div className="field">
              <label htmlFor="work-order">Work order</label>
              <select
                id="work-order"
                className="form-select"
                disabled={pending || !form.workOrder}
                value={form.workOrder}
                onChange={(e) => update("workOrder", e.target.value)}
                required
              >
                {!form.workOrder && (
                  <option value="">No unassigned work orders</option>
                )}
                {options?.workOrders.map((o) => (
                  <option key={o.code} value={o.code}>
                    {o.label || o.code}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="employee">Employee</label>
              <select
                id="employee"
                disabled={pending}
                className="form-select"
                value={form.employeeId}
                onChange={(e) => update("employeeId", e.target.value)}
                required
              >
                {options?.employees.map((e) => (
                  <option key={e.id} value={e.id}>
                    {e.name} · {e.department}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="machine">Machine</label>
              <select
                id="machine"
                disabled={pending}
                className="form-select"
                value={form.machineId}
                onChange={(e) => update("machineId", e.target.value)}
                required
              >
                {options?.machines.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.name}
                  </option>
                ))}
              </select>
            </div>
            <div className="row g-3">
              <div className="col-6 field">
                <label htmlFor="start">Start time</label>
                <input
                  id="start"
                  disabled={pending}
                  className="form-control"
                  type="time"
                  step="1"
                  value={form.start}
                  onChange={(e) => update("start", e.target.value)}
                  required
                />
              </div>
              <div className="col-6 field">
                <label htmlFor="end">End time</label>
                <input
                  id="end"
                  disabled={pending}
                  className="form-control"
                  type="time"
                  step="1"
                  value={form.end}
                  onChange={(e) => update("end", e.target.value)}
                  required
                />
              </div>
            </div>
            {result && (
              <div className={`notice ${result.kind}`} role="status">
                <strong>
                  {result.kind === "error"
                    ? "Assignment not available"
                    : result.check
                      ? "Availability checked"
                      : "All set"}
                </strong>
                <p>{result.message}</p>
                {conflictItems.length > 0 && (
                  <ul>
                    {conflictItems.map((item, i) => (
                      <li key={i}>{item}</li>
                    ))}
                  </ul>
                )}
                {suggested && (
                  <button
                    className="suggestion"
                    type="button"
                    onClick={() => {
                      setDate(suggested.slice(0, 10));
                      setForm({
                        ...form,
                        start: time(suggested),
                        end: time(result.data.suggestedEnd),
                      });
                      setResult(null);
                    }}
                  >
                    Use suggested time: {time(suggested)}–
                    {time(result.data.suggestedEnd)} →
                  </button>
                )}
                {result.check && (
                  <small>Availability is rechecked when you confirm.</small>
                )}
              </div>
            )}
            <button
              className="btn primary-btn w-100"
              type="button"
              disabled={pending || loading || !form.workOrder}
              onClick={(e) => {
                if (e.currentTarget.form?.reportValidity()) {
                  submit(false);
                }
              }}
            >
              {pending ? "Working…" : "Confirm assignment"} <span>→</span>
            </button>
            <button
              className="btn secondary-btn w-100"
              type="submit"
              disabled={pending || loading || !form.workOrder}
              value="check"
            >
              Check availability <span>↗</span>
            </button>
          </form>
        </section>
      </div>
    </div>
  );
}

function Cutting({ request }) {
  const [stock, setStock] = useState("6000");
  const [kerf, setKerf] = useState("3");
  const nextRowId = useRef(3);
  const [rows, setRows] = useState([
    { id: 1, orderReference: "ORD-1041", lengthMm: "3400", quantity: "3" },
    { id: 2, orderReference: "ORD-1042", lengthMm: "2500", quantity: "3" },
  ]);
  const [result, setResult] = useState(null);
  const [comparison, setComparison] = useState(null);
  const [error, setError] = useState("");
  const [pending, setPending] = useState(false);
  useEffect(() => { setComparison(null); }, [stock, kerf, rows]);
  function change(id, key, value) {
    setRows(rows.map((r) => (r.id === id ? { ...r, [key]: value } : r)));
    setResult(null);
    setError("");
  }
  async function generate(e) {
    e.preventDefault();
    setPending(true);
    setError("");
    setResult(null);
    setComparison(null);
    try {
      const compare = e.nativeEvent.submitter?.value === "compare";
      const data = await request(compare ? "/cutting-plans/compare" : "/cutting-plans/generate", {
        method: "POST",
        body: JSON.stringify({
          stockLengthMm: Number(stock),
          kerfMm: Number(kerf),
          demands: rows.map(({ orderReference, lengthMm, quantity }) => ({
            orderReference,
            lengthMm: Number(lengthMm),
            quantity: Number(quantity),
          })),
        }),
      });
      setResult(compare ? data.exact.plan : data);
      if (compare) setComparison(data);
    } catch (e) {
      setError(e.message);
    } finally {
      setPending(false);
    }
  }
  return (
    <div className="content">
      <div className="page-heading">
        <div>
          <div className="eyebrow">PRODUCTION / MATERIAL PLANNING</div>
          <h1>
            Cutting planner<span className="heading-period">.</span>
          </h1>
          <p>Combine demand for one material profile.</p>
        </div>
      </div>
      <div className="section-line">
        <span>CUTTING PLAN</span>
        <span>ONE COMPATIBLE MATERIAL PROFILE PER PLAN</span>
      </div>
      <div className="cutting-layout">
        <section className="cut-input" aria-labelledby="cut-input-heading">
          <div className="panel-heading compact">
            <div>
              <div className="eyebrow">INPUT / MATERIAL DEMAND</div>
              <h2 id="cut-input-heading">Build a cutting plan</h2>
              <p>Combine demand for the same material profile.</p>
            </div>
          </div>
          <form onSubmit={generate}>
            <div className="row g-3 parameters">
              <div className="col-6 field">
                <label htmlFor="stock">
                  Stock length <span>mm</span>
                </label>
                <input
                  className="form-control"
                  id="stock"
                  disabled={pending}
                  type="number"
                  min="1"
                  step="1"
                  value={stock}
                  onChange={(e) => {
                    setStock(e.target.value);
                    setResult(null);
                    setError("");
                  }}
                  required
                />
              </div>
              <div className="col-6 field">
                <label htmlFor="kerf">
                  Saw kerf <span>mm / cut</span>
                </label>
                <input
                  className="form-control"
                  id="kerf"
                  disabled={pending}
                  type="number"
                  min="0"
                  step="1"
                  value={kerf}
                  onChange={(e) => {
                    setKerf(e.target.value);
                    setResult(null);
                    setError("");
                  }}
                  required
                />
              </div>
            </div>
            <div className="demand-heading">
              <div>
                <span className="eyebrow">ORDER DEMAND</span>
                <p>Enter required finished lengths.</p>
              </div>
              <button
                type="button"
                disabled={pending || rows.length >= 200}
                onClick={() => {
                  setRows([
                    ...rows,
                    {
                      id: nextRowId.current++,
                      orderReference: "",
                      lengthMm: "",
                      quantity: "1",
                    },
                  ]);
                  setResult(null);
                  setError("");
                }}
              >
                + Add row
              </button>
            </div>
            <div className="demand-list">
              {rows.map((r, index) => (
                <div className="demand-row" key={r.id}>
                  <div className="row-number">
                    {String(index + 1).padStart(2, "0")}
                  </div>
                  <div className="demand-fields">
                    <div className="field">
                      <label htmlFor={`order-${r.id}`}>Order reference</label>
                      <input
                        id={`order-${r.id}`}
                        disabled={pending}
                        className="form-control"
                        value={r.orderReference}
                        onChange={(e) =>
                          change(r.id, "orderReference", e.target.value)
                        }
                        required
                      />
                    </div>
                    <div className="field">
                      <label htmlFor={`length-${r.id}`}>
                        Length <span>mm</span>
                      </label>
                      <input
                        id={`length-${r.id}`}
                        disabled={pending}
                        className="form-control"
                        type="number"
                        min="1"
                        step="1"
                        value={r.lengthMm}
                        onChange={(e) =>
                          change(r.id, "lengthMm", e.target.value)
                        }
                        required
                      />
                    </div>
                    <div className="field">
                      <label htmlFor={`qty-${r.id}`}>Qty</label>
                      <input
                        id={`qty-${r.id}`}
                        disabled={pending}
                        className="form-control"
                        type="number"
                        min="1"
                        step="1"
                        value={r.quantity}
                        onChange={(e) =>
                          change(r.id, "quantity", e.target.value)
                        }
                        required
                      />
                    </div>
                  </div>
                  <button
                    className="remove-row"
                    type="button"
                    aria-label={`Remove demand row ${index + 1}`}
                    disabled={pending || rows.length === 1}
                    onClick={() => {
                      setRows(rows.filter((x) => x.id !== r.id));
                      setResult(null);
                      setError("");
                    }}
                  >
                    ×
                  </button>
                </div>
              ))}
            </div>
            {error && (
              <div className="notice error" role="alert">
                {error}
              </div>
            )}
            <button className="btn primary-btn w-100" disabled={pending}>
              {pending ? "Generating…" : "Generate cutting plan"} <span>→</span>
            </button>
            <button className="btn secondary-btn w-100" name="action" value="compare" disabled={pending}>
              Compare exact and heuristic methods (up to 20 pieces)
            </button>
          </form>
        </section>
        <section className="cut-output" aria-labelledby="output-heading">
          <div className="panel-heading compact">
            <div>
              <div className="eyebrow">OUTPUT / CUTTING PATTERN</div>
              <h2 id="output-heading">Plan results</h2>
              <p>
                {result
                  ? "A feasible plan for the demand entered."
                  : "Your generated plan will appear here."}
              </p>
            </div>
            <span className="output-tag">
              {result ? "PLAN GENERATED" : "AWAITING INPUT"}
            </span>
          </div>
          {result ? (
            <>
              {comparison && <div className="notice info-note" role="status">
                <p>Identical unlimited bars; one kerf per piece. This comparison does not reserve stock.</p>
                <p>First fit: {comparison.firstFit.barsUsed} bars · Best fit: {comparison.bestFit.barsUsed} bars · Exact search: {comparison.exact.plan.barsUsed} bars.</p>
                <p>{comparison.exact.optimal ? "Optimality proved" : "Incomplete search: feasible result only"} · Lower bound {comparison.exact.lowerBound} bars · {comparison.exact.nodes} search nodes.</p>
              </div>}
              <div className="metrics">
                <div>
                  <span>STOCK BARS</span>
                  <strong>{result.barsUsed}</strong>
                  <small>lengths used</small>
                </div>
                <div>
                  <span>UTILISATION</span>
                  <strong>
                    {Number(result.utilizationPercent).toFixed(1)}
                    <i>%</i>
                  </strong>
                  <small>of stock length</small>
                </div>
                <div>
                  <span>UNUSED</span>
                  <strong>{mm(result.unusedLengthMm)}</strong>
                  <small>mm remaining</small>
                </div>
              </div>
              <div className="bars-title">
                <span>BAR-BY-BAR BREAKDOWN</span>
                <span>
                  {result.pieceCount} PIECES / {mm(result.kerfLossMm)} MM KERF
                  LOSS
                </span>
              </div>
              <div className="bars-list">
                {result.bars.map((bar, index) => {
                  const barKerfMm =
                    bar.usedLengthMm -
                    bar.pieces.reduce((sum, p) => sum + p.lengthMm, 0);
                  return (
                    <div className="bar-row" key={index}>
                      <div className="bar-label">
                        <strong>BAR {String(index + 1).padStart(2, "0")}</strong>
                        <span>
                          {mm(bar.usedLengthMm)} mm used <b> / </b>{" "}
                          {mm(bar.remainingLengthMm)} mm unused
                        </span>
                      </div>
                      <div
                        className="bar-visual"
                        aria-label={`Bar ${index + 1}: ${bar.pieces.map((p) => `${p.orderReference}, ${p.lengthMm} millimetres`).join("; ")}; ${bar.remainingLengthMm} millimetres unused`}
                      >
                        {bar.pieces.map((piece, i) => (
                          <div
                            key={i}
                            className={`piece piece-${i % 3}`}
                            style={{
                              width: `${(piece.lengthMm / result.stockLengthMm) * 100}%`,
                            }}
                            title={`${piece.orderReference}: ${piece.lengthMm} mm`}
                          >
                            <span>{mm(piece.lengthMm)}</span>
                          </div>
                        ))}
                        {barKerfMm > 0 && (
                          <div
                            className="kerf-segment"
                            style={{
                              width: `${(barKerfMm / result.stockLengthMm) * 100}%`,
                            }}
                            title={`Kerf loss: ${mm(barKerfMm)} mm`}
                          />
                        )}
                        {bar.remainingLengthMm > 0 && (
                          <div className="waste" style={{ flex: 1 }} />
                        )}
                      </div>
                      <div className="piece-legend">
                        {bar.pieces.map((p, i) => (
                          <span key={i}>
                            <i className={`swatch swatch-${i % 3}`} />
                            {p.orderReference} · {mm(p.lengthMm)} mm
                          </span>
                        ))}
                        {barKerfMm > 0 && (
                          <span>
                            <i className="swatch kerf-swatch" />
                            Kerf · {mm(barKerfMm)} mm
                          </span>
                        )}
                        {bar.remainingLengthMm > 0 && (
                          <span>
                            <i className="swatch waste-swatch" />
                            Unused · {mm(bar.remainingLengthMm)} mm
                          </span>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
              <p className="result-note">
                Lengths are in millimetres. Kerf loss is included in used
                length.
              </p>
            </>
          ) : (
            <div className="output-empty">
              <div className="empty-graphic">
                <span />
                <span />
                <span />
              </div>
              <strong>No plan generated.</strong>
              <p>
                Add the required lengths and generate a plan to see how each
                stock bar is used.
              </p>
            </div>
          )}
        </section>
      </div>
    </div>
  );
}

function Workforce({ request }) {
  const [data, setData] = useState({ employees: [], machines: [], machineCapabilities: [], qualifications: [], leave: [], workloads: [] });
  const [catalog, setCatalog] = useState({ departments: [], skills: [], shifts: [] });
  const [employeeId, setEmployeeId] = useState(null);
  const [machineId, setMachineId] = useState(null);
  const [employee, setEmployee] = useState({ name: "", department: "Cutting", skill: "CUTTING", additionalSkills: [], shiftStart: "09:00", shiftEnd: "18:00" });
  const [machine, setMachine] = useState({ name: "", skill: "CUTTING", active: true, additionalSkills: [] });
  const [message, setMessage] = useState("");
  const [pending, setPending] = useState(false);
  async function load() { setData(await request("/workforce")); }
  useEffect(() => { load().catch(error => setMessage(error.message)); }, []);
  async function save(event, type, values) {
    event.preventDefault();
    setPending(true);
    setMessage("");
    try {
      const id = type === "employees" ? employeeId : machineId;
      await request("/workforce/" + type + (id == null ? "" : "/" + id), { method: id == null ? "POST" : "PUT", body: JSON.stringify(values) });
      setMessage(id == null ? "Resource added." : "Resource updated.");
      if (type === "employees") { setEmployeeId(null); setEmployee({ name: "", department: "Cutting", skill: "CUTTING", additionalSkills: [], shiftStart: "09:00", shiftEnd: "18:00" }); }
      else { setMachineId(null); setMachine({ name: "", skill: "CUTTING", active: true, additionalSkills: [] }); }
      await load();
    } catch (error) { setMessage(error.message); }
    finally { setPending(false); }
  }
  return <div className="content">
    <div className="page-heading"><h1>Factory setup</h1></div>
    {message && <p className="notice" role="status">{message}</p>}
    <div className="assignment-layout">
      <section className="form-panel"><h2>{employeeId == null ? "Add employee" : "Edit employee"}</h2>
        <form onSubmit={event => save(event, "employees", employee)}>
          <div className="field"><label htmlFor="employee-name">Name</label>
            <input id="employee-name" className="form-control" maxLength="100" required value={employee.name}
              onChange={(event) => setEmployee({ ...employee, name: event.target.value })} /></div>
          <div className="field"><label htmlFor="employee-department">Department</label>
            <select id="employee-department" className="form-select" value={employee.department}
              onChange={(event) => setEmployee({ ...employee, department: event.target.value })}>
              {catalog.departments.map((value) => <option key={value}>{value}</option>)}
            </select></div>
          <div className="field"><label htmlFor="employee-skill">Skill</label>
            <select id="employee-skill" className="form-select" value={employee.skill}
              onChange={(event) => setEmployee({ ...employee, skill: event.target.value })}>
              {catalog.skills.map((value) => <option key={value}>{value}</option>)}
            </select></div>
          <fieldset>
            <legend>Additional qualifications</legend>
            {catalog.skills.filter((value) => value !== employee.skill).map((value) =>
              <label className="field" key={value}><input type="checkbox"
                checked={employee.additionalSkills.includes(value)}
                onChange={(event) => {
                  const additionalSkills = event.target.checked
                    ? [...employee.additionalSkills, value] : employee.additionalSkills.filter((skill) => skill !== value);
                  setEmployee({ ...employee, additionalSkills });
                }} /> {value}</label>)}
          </fieldset>
          <div className="field"><label htmlFor="employee-shift">Shift</label>
            <select id="employee-shift" className="form-select" value={employee.shiftStart + "-" + employee.shiftEnd}
              onChange={(event) => {
                const [shiftStart, shiftEnd] = event.target.value.split("-");
                setEmployee({ ...employee, shiftStart, shiftEnd });
              }}>
              {catalog.shifts.map((row) => <option key={row.NAME} value={row.SHIFT_START + "-" + row.SHIFT_END}>{row.NAME}</option>)}
            </select></div>
          <button className="btn primary-btn" disabled={pending}>{employeeId == null ? "Add employee" : "Save employee"}</button>
          {employeeId != null && <button type="button" onClick={() => { setEmployeeId(null); setEmployee({ name: "", department: "Cutting", skill: "CUTTING", additionalSkills: [], shiftStart: "09:00", shiftEnd: "18:00" }); }}>Cancel edit</button>}
        </form>
        <h2>Employees</h2>
        <ul>{data.employees.map((row) => {
          const additionalSkills = data.qualifications.filter((item) => item.EMPLOYEE_ID === row.ID).map((item) => item.SKILL_CODE);
          const workload = data.workloads.find((item) => item.EMPLOYEE_ID === row.ID);
          const hours = Math.round((workload?.SECONDS ?? 0) / 36) / 100;
          return <li key={row.ID}>
            {row.NAME} · {row.DEPARTMENT} · {[row.SKILL, ...additionalSkills].join(", ")} · {row.SHIFT_START}–{row.SHIFT_END}
            {" · "}{workload?.JOBS ?? 0} current jobs, {hours} hours{" "}
            <button type="button" onClick={() => {
              setEmployeeId(row.ID);
              setEmployee({ name: row.NAME, department: row.DEPARTMENT, skill: row.SKILL, additionalSkills,
                shiftStart: row.SHIFT_START, shiftEnd: row.SHIFT_END });
            }}>Edit {row.NAME}</button>
          </li>;
        })}</ul>
      </section>
      <section className="form-panel"><h2>{machineId == null ? "Add machine" : "Edit machine"}</h2>
        <form onSubmit={event => save(event, "machines", machine)}>
          <div className="field"><label htmlFor="machine-name">Name</label><input id="machine-name" className="form-control" required maxLength="100" value={machine.name} onChange={event => setMachine({...machine, name:event.target.value})}/></div>
          <div className="field"><label htmlFor="machine-skill">Skill</label><select id="machine-skill" className="form-select" value={machine.skill} onChange={event => setMachine({...machine, skill:event.target.value})}>{catalog.skills.map((value) => <option key={value}>{value}</option>)}</select></div>
          {catalog.skills.length > 1 && <fieldset className="field">
            <legend>Additional machine capabilities</legend>
            {catalog.skills.filter((skill) => skill !== machine.skill).map((skill) => <label key={skill}>
              <input type="checkbox" checked={machine.additionalSkills.includes(skill)} onChange={(event) =>
                setMachine({ ...machine, additionalSkills: event.target.checked ? [...machine.additionalSkills, skill]
                  : machine.additionalSkills.filter((entry) => entry !== skill) })} /> {skill}
            </label>)}
          </fieldset>}
          <div className="field"><label><input type="checkbox" checked={machine.active} onChange={event => setMachine({...machine, active:event.target.checked})}/> Active</label></div>
          <button className="btn primary-btn" disabled={pending}>{machineId == null ? "Add machine" : "Save machine"}</button>
          {machineId != null && <button type="button" onClick={() => { setMachineId(null); setMachine({ name: "", skill: "CUTTING", active: true, additionalSkills: [] }); }}>Cancel edit</button>}
        </form>
        <h2>Machines</h2><ul>{data.machines.map((row) => {
          const additionalSkills = data.machineCapabilities.filter((entry) => entry.MACHINE_ID === row.ID).map((entry) => entry.SKILL_CODE);
          return <li key={row.ID}>{row.NAME} · {[row.SKILL, ...additionalSkills].join(", ")} · {row.ACTIVE ? "Active" : "Inactive"}
            {" "}<button type="button" onClick={() => {
              setMachineId(row.ID);
              setMachine({ name: row.NAME, skill: row.SKILL, active: Boolean(row.ACTIVE), additionalSkills });
            }}>Edit {row.NAME}</button>
          </li>;
        })}</ul>
      </section>
    </div>
    <FactoryAdministration request={request} employees={data.employees} onCatalog={setCatalog} leave={data.leave} onResources={load} />
  </div>;
}
export default App;
