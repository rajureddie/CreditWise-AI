import React, { useEffect, useRef, useState } from 'react';
import { AlertCircle, ArrowUpRight, Bot, CalendarDays, ClipboardCheck, Gift, Mail, MessageCircle, Paperclip, Receipt, RotateCcw, Send, Ticket, UserPlus } from 'lucide-react';
import { AgentRunReport, AgentWorkspace, AgentWorkspaceStart } from './AgentWorkspace';
import { cancelChatAction, clearChatConversation, confirmChatAction, previewChatImport, sendChatMessage, templateUrl, transactionTemplateUrl } from './api';
import { campaignMonthName, currentCampaignMonth } from './campaignDates';
import { readChatHistory, saveChatHistory } from './chatHistory';

const quickActions = [
  { title: 'Find birthdays', detail: 'Look up next month’s birthdays', prompt: 'Who has a birthday next month?', Icon: Gift },
  { title: 'Check voucher eligibility', detail: 'See who qualifies this month', prompt: 'Show me eligible vouchers this month.', Icon: Ticket },
  { title: 'Find top spenders', detail: 'Rank customers by last month’s net spending', prompt: 'Show the top 10 spenders last month', Icon: Receipt },
  { title: 'Check campaign results', detail: 'See email delivery and vouchers issued', prompt: 'Show campaign results for this month', Icon: CalendarDays },
];

const additionalPrompts = [
  { text: 'Show customers who spent over ₹10,000 last month', Icon: Receipt },
  { text: 'Summarize this month’s campaign', Icon: CalendarDays },
  { text: 'Show customer transaction totals for this year', Icon: Receipt },
  { text: 'Show agent activity', Icon: MessageCircle },
  { text: 'Review running this month’s campaign', Icon: CalendarDays },
  { text: 'Review this month’s demo campaign', Icon: CalendarDays },
  { text: 'Help me add a customer. Ask me for the required details.', Icon: UserPlus },
  { text: 'Help me add a transaction. Ask me for the required details.', Icon: Receipt },
];

function ChatStart({ onSend, onAttach }) {
  return (
    <div className="chat-start">
      <div className="chat-intro">
        <div className="chat-orb-illustration" aria-hidden="true">
          <span className="chat-orb-path" />
          <span className="chat-orb" />
          <span className="chat-orb-icon"><MessageCircle size={27} strokeWidth={1.55} /></span>
        </div>
        <h2>What would you like to do?</h2>
        <p>Find customers, check eligibility, or prepare a change in Chat.</p>
      </div>
      <div className="chat-shortcuts">
        <div className="chat-quick-actions">
          {quickActions.map(({ title, detail, prompt, Icon }) => (
            <button key={title} type="button" className="chat-quick-action" onClick={() => onSend(prompt)}>
              <span className="chat-shortcut-icon"><Icon size={18} strokeWidth={1.7} aria-hidden="true" /></span>
              <ArrowUpRight className="chat-shortcut-arrow" size={15} aria-hidden="true" />
              <span><strong>{title}</strong><small>{detail}</small></span>
            </button>
          ))}
        </div>
        <details className="chat-more-prompts">
          <summary>More prompts</summary>
          <button type="button" className="starter-link" onClick={onAttach}>
            <Paperclip size={17} aria-hidden="true" /><span>Import a customer or transaction CSV</span>
            <ArrowUpRight size={16} aria-hidden="true" />
          </button>
          {additionalPrompts.map(({ text, Icon }) => (
            <button key={text} type="button" className="starter-link" onClick={() => onSend(text)}>
              <Icon size={17} strokeWidth={1.7} aria-hidden="true" /><span>{text}</span>
              <ArrowUpRight size={16} aria-hidden="true" />
            </button>
          ))}
        </details>
      </div>
    </div>
  );
}

function LookupContext({ lookup, agenticMode, active, blocked, onSend }) {
  const canPage = active && lookup.pages > 1 && !blocked;
  return (
    <div className="chat-result-context">
      <ul className="chat-filter-list" aria-label="Lookup filters">
        <li>Source · {lookup.source}</li>
        {lookup.month && <li>{lookup.spendingMonth ? 'Campaign month · ' : 'Month · '}{lookup.month}</li>}
        {lookup.spendingMonth && <li>Spending month · {lookup.spendingMonth}</li>}
        {lookup.filters.map((filter) => <li key={filter}>{filter}</li>)}
      </ul>
      {canPage && <div className="chat-result-controls" aria-label="Results pages">
        <button type="button" className="button" disabled={lookup.page <= 1}
          onClick={() => onSend(`Page ${Math.min(lookup.page - 1, lookup.pages)}`)}>Previous</button>
        <span>Page {lookup.page} of {lookup.pages}</span>
        <button type="button" className="button" disabled={lookup.page >= lookup.pages}
          onClick={() => onSend(`Page ${lookup.page + 1}`)}>Next</button>
      </div>}
      {agenticMode && active && !blocked && lookup.followups?.length > 0 && <div className="chat-result-controls">
        {lookup.followups.map(({ agent, month }) => {
          const label = agent === 'email' ? 'birthday email agent' : 'voucher agent';
          return <button key={agent} type="button" className="button" onClick={() => onSend(`Review the ${label} for ${month}`)}>
            Review {label}
          </button>;
        })}
      </div>}
    </div>
  );
}

function AgentLookupSteps({ steps, agenticMode, active, blocked, onSend }) {
  return (
    <section className="chat-agent-sources" aria-label="Sources checked">
      <h2>Sources checked</h2>
      {steps.map(({ reply, table, lookup, limited }, index) => (
        <details key={index} className="chat-agent-source" open={steps.length === 1 || undefined}>
          <summary>{lookup.source}{lookup.month ? ` · ${lookup.month}` : ''}</summary>
          <p className="chat-text">{reply}</p>
          {table && <LookupTable table={table} />}
          {limited && <p className="chat-source-note">Showing the first {table.rows.length} rows. Ask for this lookup on its own to browse the full results.</p>}
          <LookupContext lookup={lookup} agenticMode={agenticMode} active={active && steps.length === 1}
            blocked={blocked} onSend={onSend} />
        </details>
      ))}
    </section>
  );
}

function AgentExplanation({ text }) {
  const parts = text.split(/(\*\*[^*\r\n]+\*\*|\x60[^\x60\r\n]+\x60)/);
  return <p className="chat-text">{parts.map((part, index) => {
    if (index % 2 === 0) return part;
    if (part.startsWith('**')) return <strong key={index}>{part.slice(2, -2)}</strong>;
    return <code key={index}>{part.slice(1, -1)}</code>;
  })}</p>;
}

const importStatuses = [
  ['READY', 'Ready', 'ready'], ['ADDED', 'Added', 'added'], ['DUPLICATE', 'Duplicates', 'duplicates'],
  ['INVALID', 'Invalid', 'invalid'], ['SKIPPED', 'Skipped', 'skipped'],
];
const importPageSize = 15;

function ImportReport({ report }) {
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const rows = report.rows.filter((row) => !status || row.status === status);
  const pages = Math.max(1, Math.ceil(rows.length / importPageSize));
  const current = Math.min(page, pages - 1);
  return (
    <section className="chat-import-report" aria-label="CSV results">
      <div className="chat-result-controls">
        <button type="button" className="button" aria-pressed={!status} onClick={() => { setStatus(''); setPage(0); }}>
          All {report.total}
        </button>
        {importStatuses.filter(([, , field]) => report[field] > 0).map(([value, label, field]) => (
          <button key={value} type="button" className="button" aria-pressed={status === value}
            onClick={() => { setStatus(value); setPage(0); }}>{label} {report[field]}</button>
        ))}
      </div>
      {report.rows.length < report.total && <p className="chat-text">This restored report shows the first {report.rows.length} rows.</p>}
      {rows.length ? <LookupTable table={{
        caption: report.fileName,
        headers: ['CSV row', 'Reference', 'Status', 'Reason'],
        rows: rows.slice(current * importPageSize, (current + 1) * importPageSize)
          .map((row) => [row.row, row.reference || '—', importStatuses.find(([value]) => value === row.status)?.[1] || row.status, row.reason || '—']),
      }} /> : <p className="chat-text">No rows in this group are available in the restored report.</p>}
      {pages > 1 && <div className="chat-result-controls" aria-label="CSV results pages">
        <button type="button" className="button" disabled={current === 0} onClick={() => setPage(current - 1)}>Previous</button>
        <span>Page {current + 1} of {pages}</span>
        <button type="button" className="button" disabled={current >= pages - 1} onClick={() => setPage(current + 1)}>Next</button>
      </div>}
    </section>
  );
}

function LookupTable({ table }) {
  return (
    <div className="chat-lookup">
      <table>
        <caption>{table.caption}</caption>
        <thead><tr>{table.headers.map((header) => <th scope="col" key={header}>{header}</th>)}</tr></thead>
        <tbody>{table.rows.map((row, index) => (
          <tr key={index}>{row.map((value, column) => <td key={column}>{value}</td>)}</tr>
        ))}</tbody>
      </table>
    </div>
  );
}

function ActionReview({ action, deciding, running, onDecide, coordinated }) {
  const options = action.options || [];
  const [selected, setSelected] = useState(() => options.map((option) => option.id));

  return (
    <section className={`chat-action${coordinated ? ' studio-review' : ''}`} aria-label={action.title}>
      <h2>{coordinated && <ClipboardCheck size={19} aria-hidden="true" />}{action.title}</h2>
      <p>{action.description}</p>
      <dl>{action.fields.map(({ label, value }) => (
        <div key={label}><dt>{label}</dt><dd>{coordinated && (label === 'Campaign month' || label === 'Spending month')
          ? campaignMonthName(value) : value}</dd></div>
      ))}</dl>
      {options.length > 0 && <fieldset className="demo-agent-selection">
        <legend>Agents to run</legend>
        {options.map((option) => <div key={option.id} className="demo-agent-option" data-selected={selected.includes(option.id)}>
          <label><input type="checkbox" checked={selected.includes(option.id)} disabled={deciding}
            onChange={(event) => setSelected((current) => event.target.checked ? [...current, option.id] : current.filter((id) => id !== option.id))} />
            {coordinated && (option.id === 'EMAIL' ? <Mail size={17} aria-hidden="true" /> : <Ticket size={17} aria-hidden="true" />)}
            <span><strong>{option.title}</strong><small>{option.summary}</small></span>
          </label>
          {option.affected > 0 && <details>
            <summary>Review affected customers</summary>
            <ul>{option.recipients.map(({ label, value }) => <li key={label}><strong>{label}</strong> · {value}</li>)}</ul>
            {option.affected > option.recipients.length && <small>Showing {option.recipients.length} of {option.affected}. See Campaigns for the full preview.</small>}
          </details>}
        </div>)}
      </fieldset>}
      {running && <p role="status">Running {options.filter((option) => selected.includes(option.id)).map((option) => option.title).join(' and ')}…</p>}
      <div className="chat-action-buttons">
        <button type="button" className="button primary" disabled={deciding || (options.length > 0 && selected.length === 0)}
          onClick={() => onDecide(action.id, true, selected)}>
          {deciding ? 'Working…' : coordinated ? 'Approve and run' : 'Confirm'}
        </button>
        <button type="button" className="button" disabled={deciding} onClick={() => onDecide(action.id, false)}>Cancel</button>
      </div>
    </section>
  );
}

export default function Chat({ agenticMode = false, initialGoal = '', onGoalLoaded }) {
  const [saved] = useState(() => readChatHistory(window.sessionStorage));
  const [conversationId, setConversationId] = useState(() => saved?.id || crypto.randomUUID());
  const [messages, setMessages] = useState(() => saved?.messages || []);
  const [draft, setDraft] = useState(() => initialGoal || saved?.draft || '');
  const [month, setMonth] = useState(() => goalMonth(initialGoal) || saved?.month || currentCampaignMonth());
  const [previewRevision, setPreviewRevision] = useState(0);
  const [sending, setSending] = useState(false);
  const [decision, setDecision] = useState(null);
  const [error, setError] = useState('');
  const [retryDraft, setRetryDraft] = useState(false);
  const [showImport, setShowImport] = useState(false);
  const [importResource, setImportResource] = useState('customers');
  const [file, setFile] = useState(null);
  const pending = useRef(null);
  const decisionInProgress = useRef(false);
  const transcript = useRef(null);
  const composer = useRef(null);
  const lastMessage = useRef(null);
  const latest = messages.at(-1);
  const action = latest?.action;
  const coordinated = action?.title === 'Approve coordinated campaign';
  const deciding = decision !== null;
  const running = coordinated && decision === 'confirm';
  const blocked = sending || Boolean(action);
  const stage = coordinated ? 'review' : latest?.campaignReport || latest?.lookup?.followups?.length ? 'report' : 'plan';

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (saved?.expiredReview) cancelChatAction(saved.expiredReview).catch(() => {});
  }, [saved]);
  useEffect(() => {
    saveChatHistory(window.sessionStorage, conversationId, messages, draft, month, decision === 'confirm');
  }, [conversationId, messages, draft, month, decision]);
  useEffect(() => {
    if (!initialGoal) return;
    setDraft(initialGoal);
    const selectedMonth = goalMonth(initialGoal);
    if (selectedMonth) setMonth(selectedMonth);
    onGoalLoaded();
  }, [initialGoal, onGoalLoaded]);
  useEffect(() => {
    const panel = transcript.current;
    if (!panel) return;
    if (agenticMode && coordinated) {
      const review = lastMessage.current?.querySelector('.studio-review');
      const controls = review?.querySelector('.chat-action-buttons');
      if (!controls) return;
      const viewport = panel.getBoundingClientRect();
      panel.scrollTop += Math.max(review.getBoundingClientRect().top - viewport.top - 8,
        controls.getBoundingClientRect().bottom - viewport.bottom + 12);
    } else if ((messages.at(-1)?.table || messages.at(-1)?.steps?.length || action) && lastMessage.current) {
      panel.scrollTop += lastMessage.current.getBoundingClientRect().top - panel.getBoundingClientRect().top - 18;
    } else {
      panel.scrollTop = panel.scrollHeight;
    }
  }, [messages, sending, action, agenticMode, coordinated]);

  function newChat() {
    clearChatConversation(conversationId).catch(() => {});
    setConversationId(crypto.randomUUID());
    setMessages([]);
    setDraft('');
    setError('');
    setRetryDraft(false);
    setShowImport(false);
    setFile(null);
    composer.current.focus();
  }

  async function send(input) {
    const text = input.trim();
    if (!text || pending.current || action) return;
    await requestTurn(text, (controller, next) => {
      const context = next.slice(-15).map(({ role, text: content }) => ({ role, text: content }));
      return sendChatMessage(context, controller.signal, agenticMode, conversationId);
    }, true);
  }

  async function attachCsv() {
    if (!file || pending.current || action) return;
    await requestTurn(`Review a ${importResource === 'customers' ? 'customer' : 'transaction'} CSV`,
      (controller) => previewChatImport(importResource, file, conversationId, controller.signal), false);
  }

  async function requestTurn(text, request, isChatMessage) {
    const controller = new AbortController();
    pending.current = controller;
    const next = [...messages, { role: 'user', text }];
    setMessages(next);
    if (isChatMessage) setDraft('');
    setError('');
    setRetryDraft(false);
    setSending(true);
    try {
      const result = await request(controller, next);
      if (!controller.signal.aborted) {
        const reviewedMonth = result.action?.fields.find(({ label }) => label === 'Campaign month')?.value;
        if (reviewedMonth && agenticMode) setMonth(reviewedMonth);
        setMessages([...next, { role: 'assistant', text: result.reply, table: result.steps?.length ? null : result.table, action: result.action,
          lookup: result.lookup, importReport: result.importReport, steps: result.steps }]);
        if (!isChatMessage) {
          setShowImport(false);
          setFile(null);
        }
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setMessages(messages);
        if (isChatMessage) {
          setDraft(text);
          setRetryDraft(true);
        }
        setError(failure.message);
      }
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setSending(false);
    }
  }

  async function decide(id, confirmed, agents) {
    if (decisionInProgress.current) return;
    decisionInProgress.current = true;
    setDecision(confirmed ? 'confirm' : 'cancel');
    setError('');
    const finish = (text, campaignReport = false, importReport = null) => setMessages((current) => current.map((message) =>
      message.action?.id === id ? { ...message, action: null, actionStatus: true, campaignReport,
        importReport: importReport || message.importReport, text } : message));
    try {
      if (confirmed) {
        const result = await confirmChatAction(id, agents);
        if (coordinated) setPreviewRevision((value) => value + 1);
        finish(result.reply, coordinated, result.importReport);
      } else {
        await cancelChatAction(id);
        finish('Action canceled.');
      }
    } catch (failure) {
      if (failure.status) {
        finish(failure.message);
      } else {
        setError(failure.message);
      }
    } finally {
      decisionInProgress.current = false;
      setDecision(null);
    }
  }

  const conversation = (
      <section className={`chat-card${agenticMode ? '' : ' chat-card-standard'}`} aria-label="Chat conversation">
        <div className="chat-transcript" ref={transcript}>
          {messages.length === 0 ? (
            agenticMode ? <AgentWorkspaceStart month={month} onSend={send} onAttach={() => setShowImport(true)} />
              : <ChatStart onSend={send} onAttach={() => setShowImport(true)} />
          ) : (
            <div className="chat-log" role="log" aria-label="Messages" aria-relevant="additions">
              {messages.map(({ role, text, table, action: review, actionStatus, campaignReport, lookup, importReport, steps }, index) => (
                <article key={index} ref={index === messages.length - 1 ? lastMessage : null}
                  className={`chat-message chat-message-${role}${table || review || campaignReport || lookup || importReport || steps?.length ? ' chat-message-data' : ''}`}
                  aria-label={role === 'user' ? 'You' : review || actionStatus || importReport ? 'CreditWise action' : lookup || steps?.length ? 'CreditWise lookup' : 'Chat assistant'}>
                  {role === 'assistant' && <span className="chat-avatar"><Bot size={17} aria-hidden="true" /></span>}
                  <div><p className="chat-speaker">{role === 'user' ? 'You' : lookup || review || actionStatus || importReport || steps?.length ? 'CreditWise' : 'Assistant'}</p>
                    {agenticMode && campaignReport ? <AgentRunReport text={text} /> :
                      !(agenticMode && review?.title === 'Approve coordinated campaign') &&
                      (steps?.length && !actionStatus ? <AgentExplanation text={text} />
                        : <p className="chat-text" role={actionStatus ? 'status' : undefined}>{text}</p>)}
                    {!steps?.length && table && <LookupTable table={table} />}
                    {!steps?.length && lookup && <LookupContext lookup={lookup} agenticMode={agenticMode} active={index === messages.length - 1}
                      blocked={blocked} onSend={send} />}
                    {steps?.length > 0 && <AgentLookupSteps steps={steps} agenticMode={agenticMode}
                      active={index === messages.length - 1} blocked={blocked} onSend={send} />}
                    {importReport && <ImportReport key={actionStatus ? 'result' : 'preview'} report={importReport} />}
                    {review && <ActionReview key={review.id} action={review} deciding={deciding} running={running} onDecide={decide}
                      coordinated={agenticMode && review.title === 'Approve coordinated campaign'} />}
                  </div>
                </article>
              ))}
            </div>
          )}
          {(sending || (agenticMode && running)) && <p className="chat-waiting" role="status">
            <span className="chat-waiting-indicator" aria-hidden="true"><i /><i /><i /></span>
            {running ? 'The approved agents are running…' : agenticMode ? 'Checking CreditWise data…' : 'Preparing a response…'}
          </p>}
        </div>

        <form className="chat-form" onSubmit={(event) => { event.preventDefault(); send(draft); }}>
          {error && <div className="notice notice-error" role="alert">
            <AlertCircle size={17} />{error}
            {retryDraft && <button type="button" className="button" disabled={blocked || !draft.trim()} onClick={() => send(draft)}>Retry</button>}
          </div>}
          {showImport && !action && <div className="chat-upload">
            <label>CSV type
              <select value={importResource} disabled={sending} onChange={(event) => { setImportResource(event.target.value); setFile(null); }}>
                <option value="customers">Customers</option>
                <option value="transactions">Transactions</option>
              </select>
            </label>
            <label>CSV file
              <input key={importResource} type="file" accept=".csv,text/csv" disabled={sending}
                onChange={(event) => setFile(event.target.files[0] || null)} />
            </label>
            <div className="chat-result-controls">
              <a className="text-link" href={importResource === 'customers' ? templateUrl : transactionTemplateUrl}>Download template</a>
              <button type="button" className="button" disabled={sending || !file} onClick={attachCsv}>Review CSV</button>
            </div>
          </div>}
          <div className="chat-composer">
            <button type="button" className="button chat-attach" aria-label="Attach CSV" title="Attach CSV"
              aria-expanded={showImport} disabled={blocked} onClick={() => { setShowImport(!showImport); setFile(null); }}>
              <Paperclip size={18} aria-hidden="true" />
            </button>
            <textarea ref={composer} aria-label="Message" rows={2} maxLength={4000} value={draft} disabled={sending || Boolean(action)}
              placeholder={action ? 'Confirm or cancel the action to continue' : agenticMode ? 'Ask about a campaign or customer…' : 'Type a message'}
              onChange={(event) => setDraft(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                  event.preventDefault();
                  send(draft);
                }
              }} />
            <button type="submit" className="button primary" disabled={!draft.trim() || sending || Boolean(action)}><Send size={17} /> Send</button>
          </div>
        </form>
      </section>
  );

  const resetDisabled = sending || Boolean(action) || (!messages.length && !draft && !error);
  return agenticMode ? (
    <AgentWorkspace month={month} onMonthChange={setMonth} stage={stage} running={running}
      busy={sending || Boolean(action)} revision={previewRevision} onReset={newChat} resetDisabled={resetDisabled}>
      {conversation}
    </AgentWorkspace>
  ) : (
    <>
      <section className="page-heading chat-heading">
        <div><h1>Chat</h1><p>Ask a question or review a customer, transaction, or campaign action.</p></div>
        <button type="button" className="button" onClick={newChat} disabled={resetDisabled}>
          <RotateCcw size={16} /> New chat
        </button>
      </section>
      {conversation}
    </>
  );
}

function goalMonth(text) {
  return text.match(/\b\d{4}-(?:0[1-9]|1[0-2])\b/)?.[0];
}
