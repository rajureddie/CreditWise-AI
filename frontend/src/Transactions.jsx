import React, { useEffect, useState } from 'react';
import { ArrowDownLeft, ArrowUpRight, ChevronLeft, ChevronRight, Download, Plus, Search, Upload } from 'lucide-react';
import { listTransactions, transactionTemplateUrl } from './api';
import CustomerImport from './CustomerImport';
import TransactionForm from './TransactionForm';

export const formatInr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
const ledgerDate = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });

export default function Transactions() {
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [revision, setRevision] = useState(0);
  const [list, setList] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(true);
  const [showImport, setShowImport] = useState(false);
  const [showAdd, setShowAdd] = useState(false);
  const [notice, setNotice] = useState('');

  function refreshTransactions(filter = '') {
    setPage(0);
    setQuery(filter);
    setRevision((value) => value + 1);
  }

  useEffect(() => {
    const controller = new AbortController();
    setBusy(true);
    setError('');
    listTransactions(query, page, controller.signal)
      .then(setList)
      .catch((failure) => { if (!controller.signal.aborted) setError(failure.message); })
      .finally(() => { if (!controller.signal.aborted) setBusy(false); });
    return () => controller.abort();
  }, [query, page, revision]);

  const entriesByDate = new Map();
  for (const entry of list?.transactions || []) {
    if (!entriesByDate.has(entry.transactionDate)) entriesByDate.set(entry.transactionDate, []);
    entriesByDate.get(entry.transactionDate).push(entry);
  }

  return (
    <>
      <section className="page-heading">
        <div><h1>Transactions</h1><p>Purchases and refunds used to calculate campaign spending.</p></div>
        <div className="page-actions">
          <button className="button" onClick={() => setShowImport(true)}><Upload size={16} /> Import CSV</button>
          <button className="button primary" onClick={() => setShowAdd(true)}><Plus size={17} /> Add transaction</button>
        </div>
      </section>
      {notice && <p className="notice notice-success" role="status">{notice}</p>}
      <section className="directory ledger" aria-label="Transaction ledger" aria-busy={busy}>
        <div className="directory-header">
          <div className="search"><Search size={18} /><input type="search" aria-label="Search transactions" maxLength={120}
            placeholder="Search by customer or reference" value={query} onChange={(event) => { setQuery(event.target.value); setPage(0); }} /></div>
          <a className="utility-link" href={transactionTemplateUrl} download aria-label="Download transaction CSV template"><Download size={16} /> CSV template</a>
        </div>
        <div className="table-scroll">
          <table>
            <thead><tr><th scope="col">Transaction</th><th scope="col">Customer</th><th scope="col" className="numeric">Amount</th></tr></thead>
            {!error && [...entriesByDate].map(([date, entries]) => (
              <tbody key={date}>
                <tr className="ledger-date"><th scope="rowgroup" colSpan="3"><time dateTime={date}>{ledgerDate.format(new Date(`${date}T00:00:00Z`))}</time></th></tr>
                {entries.map((row) => <tr key={row.id}>
                  <td><div className="ledger-entry"><span className={`ledger-icon${row.amount < 0 ? ' ledger-refund' : ''}`} aria-hidden="true">
                    {row.amount < 0 ? <ArrowDownLeft size={17} /> : <ArrowUpRight size={17} />}</span>
                    <div><strong className="reference">{row.transactionReference}</strong><span className="person-email">{row.amount < 0 ? 'Refund' : 'Purchase'}</span></div>
                  </div></td>
                  <td><strong>{row.customerName}</strong><span className="person-email">{row.customerReference}</span></td>
                  <td className={`numeric ledger-amount${row.amount < 0 ? ' refund-amount' : ''}`}>{formatInr.format(row.amount)}</td>
                </tr>)}
              </tbody>
            ))}
            {(error || !entriesByDate.size) && <tbody><tr><td className="empty-state" colSpan="3">
                {error ? <><p role="alert">{error}</p><button className="button" onClick={() => setRevision(revision + 1)}>Try again</button></>
                  : <p>{busy ? 'Loading transactions…' : query ? 'No transactions match your search.' : 'Add a transaction or import a CSV to get started.'}</p>}
            </td></tr></tbody>}
          </table>
        </div>
        <div className="directory-footer"><span>{list && !error ? `${list.total} transactions` : ''}</span>
          <div className="pagination">
            <button className="icon-button" aria-label="Previous transactions page" disabled={busy || page === 0} onClick={() => setPage(page - 1)}><ChevronLeft size={18} /></button>
            <button className="icon-button" aria-label="Next transactions page" disabled={busy || Boolean(error) || page + 1 >= (list?.pages || 0)}
              onClick={() => setPage(page + 1)}><ChevronRight size={18} /></button>
          </div>
        </div>
      </section>
      {showImport && <CustomerImport resource="transactions" close={() => setShowImport(false)} onImported={(count) => {
        setNotice(count > 0 ? `${count} ${count === 1 ? 'transaction' : 'transactions'} added.` : '');
        refreshTransactions();
      }} />}
      {showAdd && <TransactionForm close={() => setShowAdd(false)} onSaved={(transaction) => {
        setShowAdd(false);
        setNotice(`Transaction ${transaction.transactionReference} added for ${transaction.customerName}.`);
        refreshTransactions(transaction.transactionReference);
      }} />}
    </>
  );
}
