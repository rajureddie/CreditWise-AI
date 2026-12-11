import React, { useEffect, useState } from 'react';
import { AlertCircle, Check, Circle, RefreshCw } from 'lucide-react';
import { agentActivity, agentConfiguration } from './api';

const actionLabels = {
  check_campaign_status: 'Check campaign status',
  check_birthdays: 'Check birthdays',
  check_spending: 'Check spending',
  run_campaign: 'Run campaign',
  send_birthday_emails: 'Queue birthday emails',
  send_vouchers: 'Issue vouchers and queue voucher emails',
  orchestrator: 'Gemini request',
};
const workflowNames = { EMAIL: 'Birthday Email Agent', VOUCHER: 'Voucher Agent', COMBINED: 'Combined campaign' };

export default function AgentActivity() {
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(true);
  const [attempt, setAttempt] = useState('');

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError('');
    Promise.all([agentConfiguration(controller.signal), agentActivity(controller.signal)])
      .then(([configuration, events]) => {
        if (!controller.signal.aborted) setData({ configuration, events });
      })
      .catch((failure) => {
        if (!controller.signal.aborted) setError(failure.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [revision]);

  const events = data?.events || [];
  const attempts = [...new Map([...events].reverse().map((event) => [event.attemptId, event])).values()].reverse();
  const selected = attempts.find((event) => event.attemptId === attempt) || attempts[0];
  const timeline = selected ? events.filter((event) => event.attemptId === selected.attemptId).reverse() : [];
  const statusTone = { FAILED: 'negative', RETRYABLE: 'warning', FALLBACK: 'warning', SUCCEEDED: 'positive', SKIPPED: 'neutral' };

  return (
    <>
      <section className="page-heading">
        <div><h1>Agent activity</h1><p>Review the tools used during each campaign attempt and what they returned.</p></div>
        <button className="button" type="button" disabled={loading} onClick={() => setRevision((value) => value + 1)}>
          <RefreshCw size={16} /> Refresh
        </button>
      </section>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      <div className="activity-layout">
        <aside className="activity-controls" aria-label="Activity filters">
          {selected && <label className="field"><span>Campaign attempt</span>
            <select value={selected.attemptId} onChange={(event) => setAttempt(event.target.value)}>
              {attempts.map((event) => (
                <option key={event.attemptId} value={event.attemptId}>
                  {event.campaignMonth} · {workflowNames[event.workflow] || 'Combined campaign'} · {new Date(event.recordedAt).toLocaleString()}
                </option>
              ))}
            </select>
          </label>}
          {data && <dl><dt>Current orchestration</dt><dd>{data.configuration.geminiEnabled ? 'Gemini' : 'Java'}</dd>
            {data.configuration.geminiEnabled && <><dt>Primary model</dt><dd className="reference">{data.configuration.model}</dd>
              {data.configuration.fallbackModel && <><dt>Backup model</dt><dd className="reference">{data.configuration.fallbackModel}</dd></>}</>}
          </dl>}
        </aside>
        <section className="activity-panel" aria-labelledby="timeline-heading" aria-busy={loading}>
          <h2 id="timeline-heading">Execution timeline</h2>
          {selected && <p className="timeline-context">{workflowNames[selected.workflow] || 'Combined campaign'} · {selected.mode === 'GEMINI' ? 'Gemini' : 'Java'}</p>}
          {timeline.length ? <ol className="activity-timeline">{timeline.map((event) => {
            const Icon = event.outcome === 'SUCCEEDED' ? Check : ['FAILED', 'RETRYABLE', 'FALLBACK'].includes(event.outcome) ? AlertCircle : Circle;
            const tone = statusTone[event.outcome] || 'neutral';
            return <li key={event.id}>
              <span className={`timeline-icon ${tone}`} aria-hidden="true"><Icon size={15} /></span>
              <div className="timeline-event">
                <div><strong>{actionLabels[event.action] || event.action}</strong><span className={`pill ${tone}`}>{event.outcome.toLowerCase()}</span></div>
                <p>{event.detail}</p>
              </div>
              <time dateTime={event.recordedAt}>{new Date(event.recordedAt).toLocaleTimeString()}</time>
            </li>;
          })}</ol> : <p className="activity-empty">{loading ? 'Loading activity…' : 'Tool calls appear here after a campaign attempt.'}</p>}
        </section>
      </div>
    </>
  );
}
