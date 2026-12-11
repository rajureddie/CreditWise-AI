import React, { useEffect, useLayoutEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import {
  Activity, AlertCircle, CalendarDays, CheckCircle2, ChevronLeft, ChevronRight, Download, Pencil,
  Inbox, Landmark, MessageCircle, Plus, Receipt, Search, Ticket, Upload, UsersRound, X,
} from 'lucide-react';
import { listCustomers, templateUrl } from './api';
import CustomerForm from './CustomerForm';
import CustomerImport from './CustomerImport';
import Transactions from './Transactions';
import Campaigns from './Campaigns';
import CampaignOutput from './CampaignOutput';
import AgentActivity from './AgentActivity';
import Chat from './Chat';
import './theme.css';
import './styles.css';

const colors = ['lavender', 'ocean', 'mint', 'peach'];
const formatDate = new Intl.DateTimeFormat('en-IN', {
  timeZone: 'UTC', day: 'numeric', month: 'short', year: 'numeric',
});

function CustomerRow({ customer, edit }) {
  const initials = customer.name.split(/\s+/).slice(0, 2).map((part) => [...part][0]).join('');
  return (
    <tr>
      <td>
        <div className="person">
          <span className={`avatar ${colors[customer.id % colors.length]}`} aria-hidden="true">{initials}</span>
          <div><strong>{customer.name}</strong><span className="person-email">{customer.email}</span></div>
        </div>
      </td>
      <td><span className="reference">{customer.customerReference}</span></td>
      <td>{formatDate.format(new Date(`${customer.dateOfBirth}T00:00:00Z`))}</td>
      <td>
        <div className="email-tags">
          {customer.birthdayEmails && <span className="pill birthday">Birthday</span>}
          {customer.rewardsEmails && <span className="pill rewards">Rewards</span>}
          {!customer.birthdayEmails && !customer.rewardsEmails && <span className="muted">None enabled</span>}
        </div>
      </td>
      <td><button className="icon-button row-action" onClick={() => edit(customer)} aria-label={`Edit ${customer.name}`} title="Edit customer"><Pencil size={15} /></button></td>
    </tr>
  );
}

function Customers() {
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [list, setList] = useState(null);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState('');
  const [notice, setNotice] = useState('');
  const [dialog, setDialog] = useState(null);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setListError('');
    const timer = setTimeout(async () => {
      try {
        const result = await listCustomers(query, page, controller.signal);
        if (!controller.signal.aborted) setList(result);
      } catch (error) {
        if (!controller.signal.aborted) setListError(error.message);
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }, query ? 180 : 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [query, page, refresh]);

  function search(value) {
    setQuery(value);
    setPage(0);
  }

  function reload() {
    setRefresh((previous) => previous + 1);
  }

  function customerSaved(customer, editing) {
    setDialog(null);
    setNotice(`${customer.name} ${editing ? 'updated' : 'added to the directory'}.`);
    if (!editing) search(customer.customerReference);
    reload();
  }

  function imported(count) {
    if (count) {
      setNotice(`${count} ${count === 1 ? 'customer added' : 'customers added'} to the directory.`);
      search('');
      reload();
    }
  }

  const customers = list?.customers || [];
  const total = list?.total || 0;

  return (
    <>
          <section className="page-heading" aria-labelledby="page-title">
            <div><h1 id="page-title">Customers</h1><p>Contact details, birthdays, and email preferences.</p></div>
            <div className="page-actions">
              <button className="button" onClick={() => setDialog({ type: 'import' })}><Upload size={16} /> Import CSV</button>
              <button className="button primary" onClick={() => setDialog({ type: 'form' })}><Plus size={18} /> Add customer</button>
            </div>
          </section>

          {notice && <div className="notice notice-success" role="status"><CheckCircle2 size={18} />{notice}
            <button className="icon-button" aria-label="Dismiss message" onClick={() => setNotice('')}><X size={16} /></button>
          </div>}

          <section className="directory" aria-labelledby="directory-title" aria-busy={loading}>
            <div className="directory-header">
              <h2 className="sr-only" id="directory-title">Customer directory</h2>
              <div className="search">
                <Search size={18} aria-hidden="true" />
                <input type="search" maxLength={254} placeholder="Search name, email or reference" aria-label="Search customers"
                  value={query} onChange={(event) => search(event.target.value)} />
              </div>
              <a href={templateUrl} className="utility-link" download aria-label="Download customer CSV template"><Download size={16} /> CSV template</a>
            </div>
            <div className="table-scroll">
              <table>
                <thead><tr><th scope="col">Customer</th><th scope="col">Reference</th><th scope="col">Date of birth</th>
                  <th scope="col">Email preferences</th><th scope="col"><span className="sr-only">Actions</span></th></tr></thead>
                <tbody>
                  {listError ? <tr><td colSpan="5" className="empty-state"><AlertCircle size={23} />
                    <p role="alert">{listError}</p><button className="button" onClick={reload}>Try again</button>
                  </td></tr> : customers.length > 0 ? customers.map((customer) =>
                    <CustomerRow key={customer.id} customer={customer} edit={(record) => setDialog({ type: 'form', customer: record })} />
                  ) : <tr><td colSpan="5" className="empty-state"><UsersRound size={26} />
                    <p>{loading ? 'Loading customers…' : query ? 'No customers match your search.' : 'Your customer directory is empty.'}</p>
                    {!loading && (query
                      ? <button className="button" onClick={() => search('')}>Clear search</button>
                      : <button className="button" onClick={() => setDialog({ type: 'form' })}>Add a customer</button>)}
                  </td></tr>}
                </tbody>
              </table>
            </div>
            <div className="directory-footer">
              <span>{listError || !list ? ' ' : total === 0 ? '0 customers' :
                `Showing ${list.page * 10 + 1}–${list.page * 10 + customers.length} of ${total.toLocaleString()}`}</span>
              <div className="pagination">
                <button className="icon-button" aria-label="Previous page" disabled={loading || page === 0}
                  onClick={() => setPage(page - 1)}><ChevronLeft size={18} /></button>
                <button className="icon-button" aria-label="Next page" disabled={loading || !list || Boolean(listError) || page + 1 >= list.pages}
                  onClick={() => setPage(page + 1)}><ChevronRight size={18} /></button>
              </div>
            </div>
          </section>
      {dialog?.type === 'form' && <CustomerForm customer={dialog.customer} close={() => setDialog(null)} onSaved={customerSaved} />}
      {dialog?.type === 'import' && <CustomerImport close={() => setDialog(null)} onImported={imported} />}
    </>
  );
}

const navigation = [
  { label: 'Records', items: [
    { id: 'customers', title: 'Customers', Icon: UsersRound, View: Customers },
    { id: 'transactions', title: 'Transactions', Icon: Receipt, View: Transactions },
  ] },
  { label: 'Campaign operations', items: [
    { id: 'campaigns', title: 'Campaigns', Icon: CalendarDays, View: Campaigns },
    { id: 'vouchers', title: 'Vouchers', Icon: Ticket, View: () => <CampaignOutput resource="vouchers" /> },
    { id: 'inbox', title: 'Email history', Icon: Inbox, View: () => <CampaignOutput resource="inbox" /> },
    { id: 'agent', title: 'Agent activity', Icon: Activity, View: AgentActivity },
  ] },
  { label: 'Assistant', items: [{ id: 'chat', title: 'Chat', Icon: MessageCircle, View: Chat }] },
];
const sections = navigation.flatMap(({ label, items }) => items.map((item) => ({ ...item, group: label })));

function App() {
  const [route, setRoute] = useState(() => location.hash.slice(1));
  const [agenticMode, setAgenticMode] = useState(() => sessionStorage.getItem('creditwise.agenticMode') === 'on');
  const [campaignGoal, setCampaignGoal] = useState('');
  useEffect(() => {
    const update = () => setRoute(location.hash.slice(1));
    window.addEventListener('hashchange', update);
    return () => window.removeEventListener('hashchange', update);
  }, []);
  const { id, title, View, group } = sections.find((section) => section.id === route) || sections[0];
  const forestChat = id === 'chat' && agenticMode;
  const pageTitle = forestChat ? 'Campaign studio' : title;
  useLayoutEffect(() => {
    document.documentElement.classList.toggle('forest-chat', forestChat);
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', forestChat ? '#0d1d17' : '#17362d');
  }, [forestChat]);
  useEffect(() => { document.title = `${pageTitle} | CreditWise AI`; }, [pageTitle]);

  function toggleAgenticMode() {
    const enabled = !agenticMode;
    sessionStorage.setItem('creditwise.agenticMode', enabled ? 'on' : 'off');
    setAgenticMode(enabled);
  }

  function reviewInChat(month) {
    setCampaignGoal(`Prepare a live campaign run for ${month}.`);
    location.hash = 'chat';
  }

  return (
    <div className="layout">
      <a className="skip-link" href="#main-content" onClick={(event) => {
        event.preventDefault(); document.getElementById('main-content').focus();
      }}>Skip to content</a>
      <aside className="sidebar">
        <a className="brand" href="#customers">
          <span className="brand-mark"><Landmark size={19} strokeWidth={1.7} aria-hidden="true" /></span>
          <span>CreditWise <small>AI</small></span>
        </a>
        <nav aria-label="Main navigation">
          {navigation.map(({ label, items }) => (
            <div className="nav-group" key={label}>
              <span className="nav-label">{label}</span>
              {items.map(({ id: sectionId, title: name, Icon }) => (
                <a key={sectionId} className={`nav-link${sectionId === id ? ' nav-current' : ''}`} href={`#${sectionId}`}
                  aria-current={sectionId === id ? 'page' : undefined}><Icon size={18} strokeWidth={1.7} aria-hidden="true" />{name}</a>
              ))}
            </div>
          ))}
        </nav>
      </aside>
      <div className="workspace">
        <header className="topbar">
          <div className="breadcrumbs"><span>{group}</span><ChevronRight size={13} aria-hidden="true" /><strong>{pageTitle}</strong></div>
          <button className="agentic-switch" type="button" role="switch" aria-label="Agentic Mode"
            aria-checked={agenticMode} onClick={toggleAgenticMode}>
            Agentic Mode <span className="agentic-switch-track" aria-hidden="true" />
            <span className="agentic-switch-state" aria-hidden="true">{agenticMode ? 'On' : 'Off'}</span>
          </button>
        </header>
        <main className={`content content-${id}`} id="main-content" tabIndex={-1}>
          <View agenticMode={agenticMode} initialGoal={campaignGoal} onGoalLoaded={() => setCampaignGoal('')}
            onReviewInChat={reviewInChat} />
        </main>
      </div>
    </div>
  );
}

createRoot(document.getElementById('root')).render(<App />);
