import React, { useEffect, useRef, useState } from 'react';
import { ArrowDown, ArrowRight, CalendarDays, ChevronLeft, ChevronRight, Gift, Mail, Play } from 'lucide-react';
import { campaignHistory, listCampaignOutput, previewCampaign, runCampaign } from './api';
import Modal from './Modal';
import { formatInr } from './Transactions';

const pageSize = 10;
const prettyMonth = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric', timeZone: 'UTC' });
const shortDate = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
const businessMonth = new Intl.DateTimeFormat('sv-SE', { year: 'numeric', month: '2-digit', timeZone: 'Asia/Kolkata' });

function monthName(month) {
  return prettyMonth.format(new Date(`${month}-01T00:00:00Z`));
}

const tiers = [
  { key: 'low', name: 'Low' },
  { key: 'mid', name: 'Mid' },
  { key: 'high', name: 'High' },
];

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

export default function Campaigns() {
  const currentMonth = businessMonth.format(new Date());
  const [month, setMonth] = useState(currentMonth);
  const [view, setView] = useState('plan');
  const [result, setResult] = useState(null);
  const [filter, setFilter] = useState('all');
  const [page, setPage] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [runError, setRunError] = useState('');
  const [running, setRunning] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [outcome, setOutcome] = useState(null);
  const [history, setHistory] = useState(null);
  const [historyError, setHistoryError] = useState('');
  const [mailMode, setMailMode] = useState(null);
  const activeRequest = useRef(null);
  useEffect(() => () => activeRequest.current?.abort(), []);
  useEffect(() => {
    const controller = new AbortController();
    campaignHistory(controller.signal).then(setHistory).catch((failure) => {
      if (!controller.signal.aborted) setHistoryError(failure.message);
    });
    listCampaignOutput('inbox', 0, controller.signal).then(({ deliveryMode }) => setMailMode(deliveryMode)).catch(() => {
      if (!controller.signal.aborted) setMailMode('unavailable');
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
    try {
      const data = await previewCampaign(selectedMonth, controller.signal);
      if (!controller.signal.aborted) {
        setResult(data);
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
    setRunning(true);
    setOutcome(null);
    setRunError('');
    try {
      const response = await runCampaign(selectedMonth);
      setOutcome(response);
      setHistory((previous) => [response.run, ...(previous || []).filter((run) => run.campaignMonth !== response.run.campaignMonth)]
        .sort((first, second) => second.campaignMonth.localeCompare(first.campaignMonth)));
      setHistoryError('');
      try {
        setResult(await previewCampaign(selectedMonth));
        setPage(0);
      } catch (failure) {
        setError(failure.message);
      }
    } catch (failure) {
      setRunError(failure.message);
    } finally {
      setRunning(false);
      setConfirming(false);
    }
  }

  const rows = result?.customers.filter((customer) => {
    if (filter === 'birthday') return customer.birthdayEmailEligible;
    if (filter === 'rewards') return customer.rewardCandidate;
    return true;
  }) || [];
  const previousRun = history?.find((run) => run.campaignMonth === month);
  const latestRun = history?.[0];
  const future = month > currentMonth;
  const runLabel = previousRun ? 'Rerun campaign' : 'Run campaign';
  const deliveryLabel = mailMode === 'GMAIL' ? 'Live Gmail' : mailMode === 'TEST' ? 'Test mode' :
    mailMode === null ? 'Checking delivery mode…' : 'Delivery mode unavailable';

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
        <section className="directory" aria-label="Campaign run history">
          <div className="directory-header"><h2>Completed campaigns</h2></div>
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
                setMonth(event.target.value); setResult(null); setError(''); setOutcome(null); setRunError('');
              }} disabled={busy || running} /></label>
            <button className="button campaign-preview-button" type="submit" disabled={busy || running}>
              {busy ? 'Calculating…' : 'Preview eligibility'} <ArrowDown size={16} aria-hidden="true" />
            </button>
          </div>
        </form>
        {error && <p className="notice notice-error" role="alert">{error}</p>}
        {result && <>
          <div className="campaign-overview">
            <ReviewSummary result={result} />
            <section className="campaign-execution" aria-labelledby="campaign-execution-title">
              <h2 id="campaign-execution-title">{future ? 'Campaign execution' : runLabel}</h2>
              <span className="delivery-mode"><i className={mailMode === 'GMAIL' ? 'live' : ''} aria-hidden="true" />{deliveryLabel}</span>
              <p>{future ? 'You can run this campaign when its month begins.' : previousRun
                ? 'Queue newly eligible emails and issue any missing vouchers.'
                : 'Queue eligible emails and issue demo vouchers for this month.'}</p>
              {!future && <button className="button primary" type="button" onClick={() => setConfirming(true)} disabled={running}>
                <Play size={15} aria-hidden="true" /> {running ? 'Running…' : runLabel}
              </button>}
            </section>
          </div>
          {runError && <div className="notice notice-error" role="alert">{runError} <a href="#agent" className="text-link">Agent activity</a></div>}
          {outcome && <div className="notice notice-success" role="status">
            <span>{outcome.alreadyCompleted ? 'Campaign rechecked. No new emails or vouchers were needed.' :
              `${outcome.rerun ? 'Rerun complete.' : 'Campaign complete.'} Queued ${outcome.birthdayEmailsAdded} birthday and ${outcome.rewardEmailsAdded} reward emails. Issued ${outcome.vouchersAdded} demo vouchers.`}</span>
            <a href="#inbox" className="text-link">Email history</a>
          </div>}
          <section className="directory" aria-label="Customer campaign results">
            <div className="directory-header"><h2>Customer eligibility</h2>
              <label className="row-filter">Show<select value={filter} onChange={(event) => { setFilter(event.target.value); setPage(0); }}>
                <option value="all">All customers</option><option value="birthday">Birthday email recipients</option>
                <option value="rewards">Voucher candidates</option>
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
                  <td>{customer.birthdayEmailEligible ? 'Eligible' : customer.birthdayMatch ? 'Email disabled' : '—'}</td>
                  <td>{customer.rewardCandidate ? <><strong>Candidate</strong><span className="person-email">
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
            <div><h2 id="recent-title">Latest completed month</h2><strong>{monthName(latestRun.campaignMonth)}</strong></div>
            <dl><div><dt>Emails queued</dt><dd>{latestRun.birthdayEmails + latestRun.rewardEmails}</dd></div>
              <div><dt>Vouchers issued</dt><dd>{latestRun.vouchers}</dd></div></dl>
            <button type="button" className="utility-link" onClick={() => setView('history')}>View run history <ArrowRight size={15} aria-hidden="true" /></button>
          </section>
        ) : <section className="campaign-intro" aria-label="Review before running">
          <h2>Review before running</h2><p>Preview the month to see birthday email recipients, spending tiers, and voucher candidates.</p>
        </section>)}
        {confirming && <Modal title={`${runLabel} for ${monthName(result.campaignMonth)}?`}
          description="CreditWise will recalculate eligibility using the latest customer and transaction records."
          close={() => setConfirming(false)} busy={running}>
          <div className="modal-body"><p>{mailMode === 'GMAIL' ? 'Eligible emails will be queued for live Gmail delivery.' :
            mailMode === 'TEST' ? 'Eligible emails will be simulated in test mode.' : 'Check Email history for the current delivery mode.'}</p></div>
          <footer className="modal-footer"><button type="button" className="button" disabled={running} onClick={() => setConfirming(false)}>Cancel</button>
            <button type="button" className="button primary" disabled={running} onClick={runSelectedMonth}>{running ? 'Running…' : runLabel}</button>
          </footer>
        </Modal>}
      </>}
    </>
  );
}
