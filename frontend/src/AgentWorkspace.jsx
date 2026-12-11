import React, { useEffect, useState } from 'react';
import {
  Activity, ArrowUpRight, CalendarDays, ChartNoAxesColumnIncreasing, Check, ClipboardCheck,
  Gift, Inbox, Mail, Paperclip, RotateCcw, Ticket, Workflow,
} from 'lucide-react';
import { campaignWorkflowPreview } from './api';
import { campaignMonthName, currentCampaignMonth } from './campaignDates';
import './agent-workspace.css';

const stages = [
  { id: 'plan', label: 'Plan', Icon: Workflow },
  { id: 'review', label: 'Approve', Icon: ClipboardCheck },
  { id: 'report', label: 'Run report', Icon: ChartNoAxesColumnIncreasing },
];

function quantity(count, label) {
  return `${count} ${label}${count === 1 ? '' : 's'}`;
}

function CampaignPreview({ month, onMonthChange, revision, busy }) {
  const [snapshot, setSnapshot] = useState(null);
  const [error, setError] = useState('');
  const [attempt, setAttempt] = useState(0);
  const preview = snapshot?.month === month && snapshot?.revision === revision ? snapshot.data : null;

  useEffect(() => {
    const controller = new AbortController();
    setError('');
    campaignWorkflowPreview(month, controller.signal).then((data) => {
      if (!controller.signal.aborted) setSnapshot({ month, revision, data });
    }).catch((failure) => {
      if (!controller.signal.aborted) setError(failure.message);
    });
    return () => controller.abort();
  }, [month, revision, attempt]);

  const email = preview?.workflows.find(({ workflow }) => workflow === 'EMAIL');
  const voucher = preview?.workflows.find(({ workflow }) => workflow === 'VOUCHER');
  return (
    <aside className="studio-aside" aria-label="Campaign context">
      <section className="studio-preview" aria-labelledby="studio-preview-title">
        <header className="studio-preview-heading">
          <h2 id="studio-preview-title">Run preview</h2>
          <span className={`studio-delivery${preview?.deliveryMode === 'GMAIL' ? ' is-live' : ''}`}>
            <span aria-hidden="true" />
            {preview ? (preview.deliveryMode === 'GMAIL' ? 'Live Gmail' : 'Test email')
              : error ? 'Email status unavailable' : 'Email status pending'}
          </span>
        </header>
        <label className="studio-month">
          <span><CalendarDays size={15} aria-hidden="true" /> Campaign month</span>
          <input type="month" value={month} min="1000-02" max={currentCampaignMonth()} disabled={busy}
            onChange={(event) => { if (event.currentTarget.validity.valid && event.currentTarget.value) onMonthChange(event.currentTarget.value); }} />
        </label>
        <div className="studio-preview-agents" aria-busy={!preview && !error}>
          <section className="studio-preview-agent">
            <span className="studio-agent-icon email"><Mail size={19} strokeWidth={1.7} aria-hidden="true" /></span>
            <div><h3>Birthday Email Agent</h3><p>{email ? `${quantity(email.emails, 'birthday email')} to queue` : 'Birthday emails'}</p></div>
          </section>
          <section className="studio-preview-agent">
            <span className="studio-agent-icon voucher"><Ticket size={19} strokeWidth={1.7} aria-hidden="true" /></span>
            <div><h3>Voucher Agent</h3><p>{voucher ? `${quantity(voucher.vouchers, 'voucher')} to issue` : 'Voucher issuance'}</p>
              {voucher && <p>{quantity(voucher.emails, 'voucher email')} to queue</p>}</div>
          </section>
        </div>
        {error && <div className="studio-preview-error" role="status">Preview unavailable.
          <button type="button" className="text-link" onClick={() => setAttempt((value) => value + 1)}>Try again</button>
        </div>}
        {!preview && !error && <p className="studio-preview-loading" role="status">Loading run preview…</p>}
      </section>
      <div className="studio-support">
        <a href="#agent"><Activity size={17} aria-hidden="true" /> Agent activity <ArrowUpRight size={15} aria-hidden="true" /></a>
        <a href="#inbox"><Inbox size={17} aria-hidden="true" /> Email history <ArrowUpRight size={15} aria-hidden="true" /></a>
      </div>
    </aside>
  );
}

export function AgentWorkspace({ children, month, onMonthChange, stage, running, busy, revision, onReset, resetDisabled }) {
  const activeStage = stages.findIndex(({ id }) => id === stage);
  return (
    <div className="agent-workspace">
      <header className="studio-hero">
        <div className="studio-hero-copy">
          <h1>Campaign studio</h1>
          <p>Coordinate birthday emails and vouchers in one approved run.</p>
        </div>
        <div className="studio-diagram" aria-hidden="true">
          <div className="studio-orbit studio-orbit-outer" />
          <div className="studio-orbit studio-orbit-inner" />
          <span className="studio-diagram-dot dot-one" /><span className="studio-diagram-dot dot-two" />
          <div className="studio-diagram-node studio-node-center"><Workflow size={30} strokeWidth={1.45} /></div>
          <div className="studio-diagram-node studio-node-mail"><Mail size={21} strokeWidth={1.55} /></div>
          <div className="studio-diagram-node studio-node-voucher"><Ticket size={21} strokeWidth={1.55} /></div>
        </div>
      </header>
      <div className="studio-layout">
        <div className="studio-conversation">
          <header className="studio-conversation-heading">
            <ol className="studio-stages" aria-label="Campaign workflow" data-running={running}>
              {stages.map(({ id, label, Icon }, index) => {
                const done = index < activeStage;
                return <li key={id} className={done ? 'stage-done' : ''} aria-current={id === stage ? 'step' : undefined}>
                  <span className="studio-stage-icon">{done ? <Check size={14} aria-hidden="true" /> : <Icon size={14} aria-hidden="true" />}</span>
                  <span>{id === 'review' && running ? 'Running' : label}</span>
                </li>;
              })}
            </ol>
            <button type="button" className="studio-reset" aria-label="New chat" title="New chat" onClick={onReset} disabled={resetDisabled}>
              <RotateCcw size={14} aria-hidden="true" /> <span>New chat</span>
            </button>
          </header>
          {children}
        </div>
        <CampaignPreview month={month} onMonthChange={onMonthChange} revision={revision} busy={busy} />
      </div>
    </div>
  );
}

export function AgentWorkspaceStart({ month, onSend, onAttach }) {
  const name = campaignMonthName(month);
  return (
    <div className="studio-start">
      <h2>What would you like to do?</h2>
      <div className="studio-starters">
        <button type="button" className="studio-starter studio-starter-plan"
          onClick={() => onSend(`Prepare a live campaign run for ${month}.`)}>
          <span className="studio-starter-icon"><ClipboardCheck size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Plan a campaign</strong><small>Review eligible work for {name}</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
        <button type="button" className="studio-starter"
          onClick={() => onSend(`Show campaign results for ${month}`)}>
          <span className="studio-starter-icon"><ChartNoAxesColumnIncreasing size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Check run results</strong><small>See vouchers and email delivery for {name}</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
        <button type="button" className="studio-starter"
          onClick={() => onSend(`Compare the birthday email recipients and voucher candidates for ${month}. Explain the difference between the counts.`)}>
          <span className="studio-starter-icon"><ChartNoAxesColumnIncreasing size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Compare campaign audiences</strong><small>Check both recipient groups for {name}</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
        <button type="button" className="studio-starter" onClick={() => onSend('Who has a birthday next month?')}>
          <span className="studio-starter-icon"><Gift size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Find birthdays</strong><small>See who has a birthday next month</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
        <button type="button" className="studio-starter" onClick={() => onSend(`Show eligible vouchers for ${month}`)}>
          <span className="studio-starter-icon"><Ticket size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Check voucher eligibility</strong><small>See who qualifies for {name}</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
        <button type="button" className="studio-starter" onClick={onAttach}>
          <span className="studio-starter-icon"><Paperclip size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Import a CSV</strong><small>Review customers or transactions</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
        <button type="button" className="studio-starter"
          onClick={() => onSend('Show customers who spent over ₹10,000 last month.')}>
          <span className="studio-starter-icon"><ChartNoAxesColumnIncreasing size={20} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>Search customer spending</strong><small>Find customers who spent over ₹10,000 last month</small></span>
          <ArrowUpRight size={17} aria-hidden="true" />
        </button>
      </div>
    </div>
  );
}

export function AgentRunReport({ text }) {
  const [title, ...details] = text.split('\n');
  return (
    <section className="studio-report" aria-label="Campaign run report">
      <h2><ChartNoAxesColumnIncreasing size={18} aria-hidden="true" />{title}</h2>
      <ul>{details.filter(Boolean).map((detail, index) => <li key={index}>{detail}</li>)}</ul>
      <a href="#agent">View agent activity <ArrowUpRight size={14} aria-hidden="true" /></a>
    </section>
  );
}
