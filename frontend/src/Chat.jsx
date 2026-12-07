import React, { useEffect, useRef, useState } from 'react';
import { AlertCircle, ArrowUpRight, Bot, CalendarDays, Gift, MessageCircle, RotateCcw, Send } from 'lucide-react';
import { cancelChatAction, confirmChatAction, sendChatMessage } from './api';

const starterMessages = [
  { text: 'Who has a birthday next month?', Icon: Gift },
  { text: 'Summarize this month’s campaign', Icon: CalendarDays },
  { text: 'Review running this month’s campaign', Icon: CalendarDays },
  { text: 'Explain how a REST API works', Icon: MessageCircle },
];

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

function ActionReview({ action, deciding, onDecide }) {
  return (
    <section className="chat-action" aria-label={action.title}>
      <h2>{action.title}</h2>
      <p>{action.description}</p>
      <dl>{action.fields.map(({ label, value }) => (
        <div key={label}><dt>{label}</dt><dd>{value}</dd></div>
      ))}</dl>
      <div className="chat-action-buttons">
        <button type="button" className="button primary" disabled={deciding} onClick={() => onDecide(action.id, true)}>
          {deciding ? 'Working…' : 'Confirm'}
        </button>
        <button type="button" className="button" disabled={deciding} onClick={() => onDecide(action.id, false)}>Cancel</button>
      </div>
    </section>
  );
}

export default function Chat() {
  const [messages, setMessages] = useState([]);
  const [draft, setDraft] = useState('');
  const [sending, setSending] = useState(false);
  const [deciding, setDeciding] = useState(false);
  const [error, setError] = useState('');
  const pending = useRef(null);
  const decisionInProgress = useRef(false);
  const transcript = useRef(null);
  const composer = useRef(null);
  const lastMessage = useRef(null);
  const action = messages.at(-1)?.action;

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    const panel = transcript.current;
    if ((messages.at(-1)?.table || action) && lastMessage.current) {
      panel.scrollTop += lastMessage.current.getBoundingClientRect().top - panel.getBoundingClientRect().top - 18;
    } else {
      panel.scrollTop = panel.scrollHeight;
    }
  }, [messages, sending, action]);

  function newChat() {
    setMessages([]);
    setDraft('');
    setError('');
    composer.current.focus();
  }

  async function send(input) {
    const text = input.trim();
    if (!text || pending.current || action) return;

    const controller = new AbortController();
    pending.current = controller;
    const next = [...messages, { role: 'user', text }];
    setMessages(next);
    setDraft('');
    setError('');
    setSending(true);
    try {
      const context = next.slice(-15).map(({ role, text: content }) => ({ role, text: content }));
      const result = await sendChatMessage(context, controller.signal);
      if (!controller.signal.aborted) {
        setMessages([...next, { role: 'assistant', text: result.reply, table: result.table, action: result.action }]);
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setMessages(messages);
        setDraft(text);
        setError(failure.message);
      }
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setSending(false);
    }
  }

  async function decide(id, confirmed) {
    if (decisionInProgress.current) return;
    decisionInProgress.current = true;
    setDeciding(true);
    setError('');
    const finish = (text) => setMessages((current) => current.map((message) =>
      message.action?.id === id ? { ...message, action: null, actionStatus: true, text } : message));
    try {
      if (confirmed) {
        const result = await confirmChatAction(id);
        finish(result.reply);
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
      setDeciding(false);
    }
  }

  return (
    <>
      <section className="page-heading chat-heading">
        <div><h1>Chat</h1><p>Ask a question or review a customer, transaction, or campaign action.</p></div>
        <button type="button" className="button" onClick={newChat} disabled={sending || Boolean(action) || (!messages.length && !draft && !error)}>
          <RotateCcw size={16} /> New chat
        </button>
      </section>

      <section className="chat-card" aria-label="Chat conversation">
        <div className="chat-transcript" ref={transcript}>
          {messages.length === 0 ? (
            <div className="chat-start">
              <div className="chat-intro">
                <span className="chat-start-icon"><MessageCircle size={24} strokeWidth={1.6} aria-hidden="true" /></span>
                <h2>What would you like to do?</h2>
                <p>Look up records, review a change, or ask a general question.</p>
              </div>
              <div className="chat-starters">
                {starterMessages.map(({ text, Icon }) => <button key={text} type="button" className="starter-link"
                  onClick={() => send(text)}><Icon size={17} strokeWidth={1.7} aria-hidden="true" /><span>{text}</span>
                  <ArrowUpRight size={16} aria-hidden="true" /></button>)}
              </div>
            </div>
          ) : (
            <div className="chat-log" role="log" aria-label="Messages" aria-relevant="additions">
              {messages.map(({ role, text, table, action: review, actionStatus }, index) => (
                <article key={index} ref={index === messages.length - 1 ? lastMessage : null}
                  className={`chat-message chat-message-${role}${table || review ? ' chat-message-data' : ''}`}
                  aria-label={role === 'user' ? 'You' : review || actionStatus ? 'CreditWise action' : table ? 'CreditWise lookup' : 'Gemini'}>
                  {role === 'assistant' && <span className="chat-avatar"><Bot size={17} aria-hidden="true" /></span>}
                  <div><p className="chat-speaker">{role === 'user' ? 'You' : table || review || actionStatus ? 'CreditWise' : 'Gemini'}</p>
                    <p className="chat-text" role={actionStatus ? 'status' : undefined}>{text}</p>
                    {table && <LookupTable table={table} />}
                    {review && <ActionReview action={review} deciding={deciding} onDecide={decide} />}
                  </div>
                </article>
              ))}
            </div>
          )}
          {sending && <p className="chat-waiting" role="status">Gemini is writing…</p>}
        </div>

        <form className="chat-form" onSubmit={(event) => { event.preventDefault(); send(draft); }}>
          {error && <p className="notice notice-error" role="alert"><AlertCircle size={17} />{error}</p>}
          <div className="chat-composer">
            <textarea ref={composer} aria-label="Message" rows={2} maxLength={4000} value={draft} disabled={sending || Boolean(action)}
              placeholder={action ? 'Confirm or cancel the action to continue' : 'Type a message'} onChange={(event) => setDraft(event.target.value)}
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
    </>
  );
}
