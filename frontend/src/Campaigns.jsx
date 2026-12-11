import React, { useEffect, useRef, useState } from 'react';
import { ArrowDown, ArrowRight, CalendarDays, ChevronLeft, ChevronRight, Gift, Mail } from 'lucide-react';
import { campaignHistory, campaignWorkflowHistory, campaignWorkflowPreview, previewCampaign, runCampaignWorkflow } from './api';
import { campaignMonthName as monthName, currentCampaignMonth } from './campaignDates';
import Modal from './Modal';
import { formatInr } from './Transactions';

const pageSize = 10;
const shortDate = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });

const tiers = [
  { key: 'low', name: 'Low' },
  { key: 'mid', name: 'Mid' },
  { key: 'high', name: 'High' },
];

const agents = {
  EMAIL: { name: 'Birthday Email Agent', action: 'Send birthday emails', Icon: Mail },
  VOUCHER: { name: 'Voucher Agent', action: 'Send vouchers', Icon: Gift },
};

function WorkflowCard({ type, preview, canRun, running, onReview, onRun }) {
  const { name, action, Icon } = agents[type];
  return (
    <section className="workflow-card" aria-label={name}>
      <header><span className="workflow-icon"><Icon size={20} strokeWidth={1.65} aria-hidden="true" /></span>
        <div><h2>{action}</h2><p>{name}</p></div>
      </header>
      {preview ? <>
        <dl className="workflow-stats">
          {type === 'VOUCHER' && <div><dt>New vouchers</dt><dd>{preview.vouchers}</dd></div>}
          <div><dt>{type === 'EMAIL' ? 'New birthday emails' : 'New voucher emails'}</dt><dd>{preview.emails}</dd></div>
        </dl>
        <p className="workflow-status">{preview.lastRun
          ? `Last run ${shortDate.format(new Date(preview.lastRun.completedAt))}` : 'No separate runs this month'}</p>
        <footer><button type="button" className="utility-link" onClick={onReview}>Review recipients <ArrowRight size={14} aria-hidden="true" /></button>
          {canRun && <button type="button" className="button primary" disabled={running} onClick={onRun}>
            {preview.lastRun ? 'Rerun agent' : action}
          </button>}
        </footer>
      </> : <p className="workflow-status">{type === 'EMAIL' ? 'Birthday greetings for customers who opted in.' :
        '₹500 demo vouchers and their separate reward emails.'}</p>}
    </section>
  );
}

function ReviewSummary({ result }) {
  return (
    <section className="campaign-review" aria-labelledby="campaign-review-title">
      <header className="section-heading"><h2 id="campaign-review-title">Eligibility preview</h2>
        <p>{monthName(result.campaignMonth)} campaign · {monthName(result.spendingMonth)} net spending</p>
      </header>
      <div className="campaign-metrics">
        <div className="campaign-metric">
          <span className="metric-label"><Mail size={16} aria-hidden="true" /> Birthday emails</span>
          <strong>{result.birthdayEmails}</strong>
          <small>{result.birthdayMatches} birthdays this month</small>
        </div>
        <div className="campaign-metric">
          <span className="metric-label"><Gift size={16} aria-hidden="true" /> Voucher candidates</span>
          <strong>{result.rewardCandidates}</strong>
          <small>At least ₹5,000 in net spending</small>
        </div>
        <div className="campaign-metric tier-metric">
          <span className="metric-label">Spending tiers</span>
          <div className="tier-track" aria-hidden="true">{tiers.filter(({ key }) => result[key] > 0).map(({ key }) =>
            <span className={`tier-${key}`} key={key} style={{ flexGrow: result[key] }} />)}</div>
          <ul className="tier-legend">{tiers.map(({ key, name }) =>
            <li key={key}><span className={`tier-${key}`} aria-hidden="true" /><b>{result[key]}</b> {name}</li>)}</ul>
        </div>
      </div>
    </section>
  );
}

export default function Campaigns({ agenticMode, onReviewInChat }) {
  const currentMonth = currentCampaignMonth();
  const [month, setMonth] = useState(currentMonth);
  const [view, setView] = useState('plan');
  const [result, setResult] = useState(null);
  const [filter, setFilter] = useState('all');
  const [page, setPage] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [runError, setRunError] = useState('');
  const [running, setRunning] = useState(false);
  const [confirming, setConfirming] = useState(null);
  const [outcome, setOutcome] = useState(null);
  const [history, setHistory] = useState(null);
  const [historyError, setHistoryError] = useState('');
  const [workflowData, setWorkflowData] = useState(null);
  const [workflowHistory, setWorkflowHistory] = useState(null);
  const [workflowHistoryError, setWorkflowHistoryError] = useState('');
  const activeRequest = useRef(null);
  const recipientTable = useRef(null);
  useEffect(() => () => activeRequest.current?.abort(), []);
  useEffect(() => {
    const controller = new AbortController();
    campaignHistory(controller.signal).then(setHistory).catch((failure) => {
      if (!controller.signal.aborted) setHistoryError(failure.message);
    });
    campaignWorkflowHistory(controller.signal).then(setWorkflowHistory).catch((failure) => {
      if (!controller.signal.aborted) setWorkflowHistoryError(failure.message);
    });
    return () => controller.abort();
  }, []);

  async function loadPreview(selectedMonth) {
    activeRequest.current?.abort();
    const controller = new AbortController();
    activeRequest.current = controller;
    setMonth(selectedMonth);
    setView('plan');
    setBusy(true);
    setError('');
    setOutcome(null);
    setRunError('');
    setResult(null);
    setWorkflowData(null);
    try {
      const [data, workflows] = await Promise.all([previewCampaign(selectedMonth, controller.signal),
        campaignWorkflowPreview(selectedMonth, controller.signal)]);
      if (!controller.signal.aborted) {
        setResult(data);
        setWorkflowData(workflows);
        setPage(0);
        setFilter('all');
      }
    } catch (failure) {
      if (!controller.signal.aborted) setError(failure.message);
    } finally {
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  async function runSelectedMonth() {
    const selectedMonth = result.campaignMonth;
    const type = confirming;
    setRunning(true);
    setOutcome(null);
    setRunError('');
    try {
      const response = await runCampaignWorkflow(selectedMonth, type);
      setOutcome({ ...response, type });
      setHistory((previous) => [response.run, ...(previous || []).filter((run) => run.campaignMonth !== response.run.campaignMonth)]
        .sort((first, second) => second.campaignMonth.localeCompare(first.campaignMonth)));
      setHistoryError('');
      try {
        const [preview, workflows, runs] = await Promise.all([previewCampaign(selectedMonth), campaignWorkflowPreview(selectedMonth), campaignWorkflowHistory()]);
        setResult(preview);
        setWorkflowData(workflows);
        setWorkflowHistory(runs);
        setWorkflowHistoryError('');
        setPage(0);
      } catch (failure) {
        setError(failure.message);
      }
    } catch (failure) {
      setRunError(failure.message);
    } finally {
      setRunning(false);
      setConfirming(null);
    }
  }

  const workflows = workflowData?.workflows || [];
  const recipientReview = workflows.find((item) => item.workflow === filter);
  const recipientByReference = new Map(recipientReview?.recipients.map((item) => [item.customerReference, item]));

  const rows = result?.customers.filter((customer) => {
    if (filter === 'birthday') return customer.birthdayEmailEligible;
    if (filter === 'rewards') return customer.rewardCandidate;
    return true;
  }) || [];
  if (recipientReview) {
    const ready = ({ customerReference }) => {
      const recipient = recipientByReference.get(customerReference);
      return Number(Boolean(recipient?.sendsEmail || recipient?.issuesVoucher));
    };
    rows.sort((left, right) => ready(right) - ready(left));
  }
  const previousRun = history?.find((run) => run.campaignMonth === month);
  const latestRun = history?.[0];
  const future = workflowData ? !workflowData.canRun : month > currentMonth;
  const mailMode = workflowData?.deliveryMode;
  const confirmation = workflows.find((item) => item.workflow === confirming);
  const deliveryLabel = mailMode === 'GMAIL' ? 'Live Gmail' : 'Test mode';

  return (
    <>
      <header className="page-heading">
        <div><h1>Campaigns</h1><p>Plan monthly birthday emails and spending rewards.</p></div>
        <div className="view-switch" aria-label="Campaign view">
          <button type="button" aria-pressed={view === 'plan'} disabled={running} onClick={() => setView('plan')}>Plan campaign</button>
          <button type="button" aria-pressed={view === 'history'} disabled={running} onClick={() => setView('history')}>Run history</button>
        </div>
      </header>
      {view === 'history' ? (
        <>
          <section className="directory workflow-history" aria-label="Separate agent runs">
            <div className="directory-header"><h2>Agent runs</h2><a className="utility-link" href="#agent">View agent activity</a></div>
            <div className="table-scroll"><table>
              <thead><tr><th scope="col">Month</th><th scope="col">Agent</th><th scope="col">Completed</th>
                <th scope="col">Email records</th><th scope="col">Vouchers issued</th></tr></thead>
              <tbody>{workflowHistory?.map((run) => <tr key={run.id}><td>{monthName(run.campaignMonth)}</td>
                <td><strong>{agents[run.workflow]?.name}</strong></td><td>{new Date(run.completedAt).toLocaleString('en-IN')}</td>
                <td>{run.birthdayEmails + run.rewardEmails}</td><td>{run.workflow === 'EMAIL' ? '—' : run.vouchers}</td></tr>)}
                {!workflowHistory?.length && <tr><td colSpan="5" className="empty-state">{workflowHistoryError ||
                  (workflowHistory === null ? 'Loading agent runs…' : 'No separate agent runs yet.')}</td></tr>}</tbody>
            </table></div>
          </section>
          <section className="directory" aria-label="Campaign run history">
          <div className="directory-header"><h2>Monthly totals</h2></div>
          <div className="table-scroll"><table>
            <thead><tr><th scope="col">Campaign</th><th scope="col">Last run</th><th scope="col">Customers</th>
              <th scope="col">Birthday emails queued</th><th scope="col">Reward emails queued</th><th scope="col">Vouchers</th>
              <th scope="col"><span className="sr-only">Actions</span></th></tr></thead>
            <tbody>{history?.map((run) => (
              <tr key={run.campaignMonth}><td><strong>{monthName(run.campaignMonth)}</strong></td>
                <td>{shortDate.format(new Date(run.completedAt))}</td><td>{run.customers}</td><td>{run.birthdayEmails}</td>
                <td>{run.rewardEmails}</td><td>{run.vouchers}</td>
                <td><button type="button" className="utility-link" onClick={() => loadPreview(run.campaignMonth)}
                  aria-label={`Preview ${monthName(run.campaignMonth)}`}>Preview <ArrowRight size={15} aria-hidden="true" /></button></td></tr>
            ))}{!history?.length && <tr><td colSpan="7" className="empty-state">{historyError ||
              (history === null ? 'Loading campaign history…' : 'No campaigns have completed yet.')}</td></tr>}</tbody>
          </table></div>
          </section>
        </>
      ) : <>
        <form className="campaign-planner" onSubmit={(event) => { event.preventDefault(); loadPreview(month); }}>
          <div className="campaign-planner-title">
            <span className="campaign-calendar"><CalendarDays size={23} strokeWidth={1.6} aria-hidden="true" /></span>
            <div><h2>{month ? monthName(month) : 'Choose a month'}</h2>
              <p>{future ? 'Preview only · future month' : previousRun ? `Last run ${shortDate.format(new Date(previousRun.completedAt))}` : 'Review eligibility for the selected month.'}</p>
            </div>
          </div>
          <div className="campaign-planner-controls">
            <label className="field"><span>Campaign month</span><input type="month" min="1000-02" max="9999-12" required value={month}
              onChange={(event) => {
                setMonth(event.target.value); setResult(null); setWorkflowData(null); setError(''); setOutcome(null); setRunError('');
              }} disabled={busy || running} /></label>
            <button className="button campaign-preview-button" type="submit" disabled={busy || running}>
              {busy ? 'Calculating…' : 'Preview eligibility'} <ArrowDown size={16} aria-hidden="true" />
            </button>
            {agenticMode && <button className="button primary" type="button" disabled={!month || future || busy || running}
              onClick={() => onReviewInChat(month)}>Review full campaign in Chat</button>}
          </div>
        </form>
        {error && <p className="notice notice-error" role="alert">{error}</p>}
        <div className="workflow-header"><h2>Campaign agents</h2>{mailMode && <span className="delivery-mode">
          <i className={mailMode === 'GMAIL' ? 'live' : ''} aria-hidden="true" />{deliveryLabel}</span>}</div>
        <div className="workflow-grid">
          {Object.keys(agents).map((type) => <WorkflowCard key={type} type={type}
            preview={workflows.find((item) => item.workflow === type)} canRun={workflowData?.canRun} running={running}
            onReview={() => { setFilter(type); setPage(0); recipientTable.current?.scrollIntoView({ block: 'start' }); }}
            onRun={() => setConfirming(type)} />)}
        </div>
        {result && <>
          {runError && <div className="notice notice-error" role="alert">{runError} <a href="#agent" className="text-link">Agent activity</a></div>}
          {outcome && <div className="notice notice-success" role="status">
            <span>{outcome.type === 'EMAIL' ? `Birthday Email Agent queued ${outcome.birthdayEmailsAdded} birthday email${outcome.birthdayEmailsAdded === 1 ? '' : 's'}.` :
              `Voucher Agent issued ${outcome.vouchersAdded} demo voucher${outcome.vouchersAdded === 1 ? '' : 's'} and queued ${outcome.rewardEmailsAdded} voucher email${outcome.rewardEmailsAdded === 1 ? '' : 's'}.`}</span>
            <a href={outcome.type === 'EMAIL' ? '#inbox' : '#vouchers'} className="text-link">{outcome.type === 'EMAIL' ? 'Email history' : 'Vouchers'}</a>
          </div>}
          <ReviewSummary result={result} />
          <section className="directory" aria-label="Customer campaign results" ref={recipientTable}>
            <div className="directory-header"><h2>{filter === 'EMAIL' ? 'Birthday email review' :
              filter === 'VOUCHER' ? 'Voucher review' : 'Customer eligibility'}</h2>
              <label className="row-filter">Show<select value={filter} onChange={(event) => { setFilter(event.target.value); setPage(0); }}>
                <option value="all">All customers</option><option value="birthday">Birthday email recipients</option>
                <option value="rewards">Voucher candidates</option><option value="EMAIL">Email Agent review</option>
                <option value="VOUCHER">Voucher Agent review</option>
              </select></label>
            </div>
            <div className="table-scroll"><table>
              <thead><tr><th scope="col">Customer</th><th scope="col" className="numeric">Net spending</th><th scope="col">Tier</th>
                <th scope="col">Birthday email</th><th scope="col">Voucher</th></tr></thead>
              <tbody>{rows.slice(page * pageSize, (page + 1) * pageSize).map((customer) => (
                <tr key={customer.customerReference}>
                  <td><strong>{customer.name}</strong><span className="person-email reference">{customer.customerReference}</span></td>
                  <td className="numeric">{formatInr.format(customer.spending)}</td>
                  <td><span className={`pill ${customer.tier === 'HIGH' ? 'positive' : customer.tier === 'MID' ? 'rewards' : 'neutral'}`}>
                    {customer.tier.toLowerCase()}</span></td>
                  <td>{filter === 'EMAIL' ? recipientByReference.get(customer.customerReference)?.emailStatus :
                    customer.birthdayEmailEligible ? 'Eligible' : customer.birthdayMatch ? 'Email disabled' : '—'}</td>
                  <td>{filter === 'VOUCHER' ? <><strong>{recipientByReference.get(customer.customerReference)?.voucherStatus}</strong>
                    <span className="person-email">{recipientByReference.get(customer.customerReference)?.emailStatus}</span></> :
                    customer.rewardCandidate ? <><strong>Candidate</strong><span className="person-email">
                    {customer.rewardEmailEnabled ? 'Reward email enabled' : 'Reward email disabled'}</span></> : '—'}</td>
                </tr>
              ))}{!rows.length && <tr><td colSpan="5" className="empty-state">No customers match this view.</td></tr>}</tbody>
            </table></div>
            <div className="directory-footer"><span>{rows.length} customers</span><div className="pagination">
              <button className="icon-button" aria-label="Previous results page" disabled={page === 0} onClick={() => setPage(page - 1)}><ChevronLeft size={18} /></button>
              <button className="icon-button" aria-label="Next results page" disabled={(page + 1) * pageSize >= rows.length}
                onClick={() => setPage(page + 1)}><ChevronRight size={18} /></button>
            </div></div>
          </section>
        </>}
        {!busy && !result && !error && (latestRun ? (
          <section className="campaign-last" aria-labelledby="recent-title">
            <div><h2 id="recent-title">Latest campaign month with activity</h2><strong>{monthName(latestRun.campaignMonth)}</strong></div>
            <dl><div><dt>Emails queued</dt><dd>{latestRun.birthdayEmails + latestRun.rewardEmails}</dd></div>
              <div><dt>Vouchers issued</dt><dd>{latestRun.vouchers}</dd></div></dl>
            <button type="button" className="utility-link" onClick={() => setView('history')}>View run history <ArrowRight size={15} aria-hidden="true" /></button>
          </section>
        ) : <section className="campaign-intro" aria-label="Review before running">
          <h2>Review before running</h2><p>Preview the month to see birthday email recipients, spending tiers, and voucher candidates.</p>
        </section>)}
        {confirmation && <Modal title={`${agents[confirming].action} for ${monthName(result.campaignMonth)}?`}
          description="CreditWise will recalculate eligibility using the latest customer and transaction records."
          close={() => setConfirming(null)} busy={running}>
          <div className="modal-body">
            <p>{confirming === 'VOUCHER' ? `${confirmation.vouchers} new demo vouchers and ${confirmation.emails} voucher emails expected.` :
              `${confirmation.emails} birthday emails expected.`} {mailMode === 'GMAIL' ? 'Email delivery uses live Gmail.' : 'Email delivery is simulated.'}</p>
            <details className="workflow-sample"><summary>Sample email</summary><strong>{confirmation.sample.subject}</strong><p>{confirmation.sample.body}</p>
              <small className="muted">The sample uses placeholders. The final wording may vary.</small></details>
          </div>
          <footer className="modal-footer"><button type="button" className="button" disabled={running} onClick={() => setConfirming(null)}>Cancel</button>
            <button type="button" className="button primary" disabled={running} onClick={runSelectedMonth}>{running ? 'Running…' : agents[confirming].action}</button>
          </footer>
        </Modal>}
      </>}
    </>
  );
}
