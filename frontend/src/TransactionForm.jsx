import React, { useEffect, useState } from 'react';
import { AlertCircle } from 'lucide-react';
import { addTransaction, listCustomers } from './api';
import Modal from './Modal';

function localDate() {
  const today = new Date();
  return [today.getFullYear(), today.getMonth() + 1, today.getDate()]
    .map((part) => String(part).padStart(2, '0')).join('-');
}

export default function TransactionForm({ close, onSaved }) {
  const [search, setSearch] = useState('');
  const [results, setResults] = useState(null);
  const [finding, setFinding] = useState(true);
  const [lookupError, setLookupError] = useState('');
  const [customer, setCustomer] = useState(null);
  const [reference, setReference] = useState('');
  const [date, setDate] = useState(localDate);
  const [amount, setAmount] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    const controller = new AbortController();
    setFinding(true);
    setLookupError('');
    const timer = setTimeout(async () => {
      try {
        const response = await listCustomers(search, 0, controller.signal);
        if (!controller.signal.aborted) setResults(response);
      } catch (failure) {
        if (!controller.signal.aborted) setLookupError(failure.message);
      } finally {
        if (!controller.signal.aborted) setFinding(false);
      }
    }, 150);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [search]);

  const options = results?.customers || [];
  const selectedOption = customer && !options.some((record) => record.customerReference === customer.customerReference);

  async function submit(event) {
    event.preventDefault();
    if (!customer || saving) return;
    setSaving(true);
    setError('');
    try {
      const saved = await addTransaction({ customerReference: customer.customerReference, transactionReference: reference,
        transactionDate: date, amount });
      onSaved(saved);
    } catch (failure) {
      setError(failure.message);
      setSaving(false);
    }
  }

  return (
    <Modal title="Add transaction" description="Record a purchase or refund for an existing customer." close={close} busy={saving}>
      <form onSubmit={submit}>
        <div className="modal-body">
          {error && <p className="notice notice-error" role="alert"><AlertCircle size={17} />{error}</p>}
          <label className="field"><span>Find a customer</span>
            <input type="search" placeholder="Search by name or reference" value={search} maxLength={120}
              disabled={saving} onChange={(event) => setSearch(event.target.value)} />
          </label>
          <label className="field"><span>Customer</span>
            <select value={customer?.customerReference || ''} required disabled={saving || finding || Boolean(lookupError)}
              onChange={(event) => setCustomer(options.find((option) => option.customerReference === event.target.value) || null)}>
              <option value="">{finding ? 'Finding customers…' : 'Select a customer'}</option>
              {selectedOption && <option value={customer.customerReference}>{customer.name} ({customer.customerReference})</option>}
              {options.map((option) => <option key={option.id} value={option.customerReference}>
                {option.name} ({option.customerReference})
              </option>)}
            </select>
          </label>
          {lookupError && <p className="notice notice-error" role="alert">{lookupError}</p>}
          {!finding && !lookupError && results?.total === 0 && (search
            ? <p className="muted">No customers match that search.</p>
            : <a href="#customers" className="text-link">Add a customer first</a>)}
          {!finding && !lookupError && results?.total > options.length &&
            <p className="muted">Refine your search to find more customers.</p>}
          <label className="field"><span>Transaction reference</span>
            <input value={reference} onChange={(event) => setReference(event.target.value)} placeholder="TX-1001"
              maxLength={40} required disabled={saving} />
          </label>
          <div className="fields">
            <label className="field"><span>Transaction date</span>
              <input type="date" value={date} min="1000-01-01" max="9999-12-31" onChange={(event) => setDate(event.target.value)}
                required disabled={saving} />
            </label>
            <label className="field"><span>Amount (₹)</span>
              <input inputMode="decimal" value={amount} onChange={(event) => setAmount(event.target.value)}
                placeholder="1500.00" maxLength={16} required disabled={saving} aria-describedby="transaction-amount-help" />
            </label>
          </div>
          <small className="muted" id="transaction-amount-help">Use a negative amount for a refund.</small>
        </div>
        <footer className="modal-footer">
          <button type="button" className="button" onClick={close} disabled={saving}>Cancel</button>
          <button type="submit" className="button primary" disabled={!customer || finding || saving || Boolean(lookupError)}>
            {saving ? 'Saving…' : 'Add transaction'}
          </button>
        </footer>
      </form>
    </Modal>
  );
}
