import React, { useState } from "react";

export default function ShopFloorReport({ request, auth, job, Field, Form }) {
  const [report, setReport] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const own = job.employeeId === auth.employeeId;
  const prefix = `/factory/jobs/${job.id}`;
  async function call(path, payload, notice) {
    setPending(true);
    setMessage(null);
    try {
      setReport(await request(prefix + path, payload == null ? {} : { method: "POST", body: JSON.stringify(payload) }));
      if (notice) setMessage({ notice });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }
  return <>
    <button type="button" className="btn secondary-btn" disabled={pending} onClick={() => call("/reports")}>Show progress and issues</button>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {report && <>
      <p>{report.reportedUnits} of {report.expectedUnits} units reported · {report.reviewed ? "Supervisor reviewed" : "Review pending"}</p>
      {own && job.status === "IN_PROGRESS" && report.reportedUnits < report.expectedUnits &&
        <Form label="Record progress" busy={pending} onSave={(v) => call("/progress", {
          ...v, completedUnits: Number(v.completedUnits), operationReference: crypto.randomUUID(),
        }, "Progress recorded.")}>
          <Field label="Cumulative completed units" name="completedUnits" type="number" min={report.reportedUnits+1} max={report.expectedUnits} />
          <Field label="Observations" name="observations" maxLength="250" optional />
        </Form>}
      {own && ["ASSIGNED", "IN_PROGRESS", "PAUSED"].includes(job.status) && <Form label="Report work issue" busy={pending}
        onSave={(v) => call("/issues", { ...v, operationReference:crypto.randomUUID() }, "Issue routed to production supervision.")}>
        <Field label="Issue category" name="category" options={[
          ["MACHINE","Machine"],["MATERIAL","Material delay"],["DURATION","Extended duration"],["QUALITY","Quality"],["OTHER","Other"],
        ]} />
        <Field label="Issue notes" name="notes" maxLength="250" />
      </Form>}
      {report.progress.length > 0 && <ul className="factory-list">{report.progress.map((entry) => <li key={entry.OPERATION_REFERENCE}>
        {entry.COMPLETED_UNITS} units · {entry.ACTOR}{entry.OBSERVATIONS && ` · ${entry.OBSERVATIONS}`}
      </li>)}</ul>}
      {report.issues.length > 0 && <ul className="factory-list">{report.issues.map((issue) => <li key={issue.ID}>
        {issue.CATEGORY} · {issue.NOTES} · {issue.RESOLVED_AT ? `Resolved by ${issue.RESOLVED_BY} · ${issue.RESOLUTION}` : "Open"}
        {report.canReview && !issue.RESOLVED_AT && <Form label="Resolve issue" busy={pending}
          onSave={(v) => call(`/issues/${issue.ID}/resolve`,v,"Issue resolved.")}>
          <Field label="Resolution" name="reason" maxLength="250" />
        </Form>}
      </li>)}</ul>}
      {report.canReview && job.status === "COMPLETED" && !report.reviewed && <Form label="Review completed assignment" busy={pending}
        onSave={(v) => call("/review",v,"Review recorded.")}>
        <Field label="Review notes" name="reason" maxLength="250" />
      </Form>}
    </>}
  </>;
}
