import React, { useState } from 'react';
import { AlertCircle } from 'lucide-react';
import { saveCustomer } from './api';
import Modal from './Modal';

const blank = {
  customerReference: '', name: '', email: '', dateOfBirth: '', birthdayEmails: false, rewardsEmails: false,
};

const fields = [
  { name: 'customerReference', label: 'Customer reference', placeholder: 'CW-1009', maxLength: 40 },
  { name: 'name', label: 'Full name', placeholder: 'Priya Sharma', maxLength: 120 },
  { name: 'email', label: 'Email address', placeholder: 'priya@example.com', maxLength: 254, type: 'email' },
  { name: 'dateOfBirth', label: 'Date of birth', type: 'date' },
];

export default function CustomerForm({ customer, close, onSaved }) {
  const [form, setForm] = useState(customer || blank);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  function setValue(name, value) {
    setForm((previous) => ({ ...previous, [name]: value }));
  }

  async function submit(event) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const saved = await saveCustomer(customer, form);
      onSaved(saved, Boolean(customer));
    } catch (failure) {
      setError(failure);
      setBusy(false);
    }
  }

  return (
    <Modal
      title={customer ? 'Edit customer' : 'Add customer'}
      description={customer ? 'Update contact details and email preferences.' : 'Add a customer to your directory.'}
      close={close}
      busy={busy}
    >
      <form onSubmit={submit}>
        <div className="modal-body">
          {error && <div className="notice notice-error" role="alert">
            <AlertCircle size={17} />
            <div>
              {error.message}
              {error.issues?.length > 0 && <ul>{error.issues.map((issue, index) =>
                <li key={`${issue.field}-${index}`}>{issue.message}</li>)}</ul>}
            </div>
          </div>}
          <div className="fields">
            {fields.map(({ name, label, type = 'text', placeholder, maxLength }) => (
              <label key={name} className="field">
                <span>{label}</span>
                <input
                  type={type}
                  value={form[name]}
                  placeholder={placeholder}
                  maxLength={maxLength}
                  min={type === 'date' ? '1000-01-01' : undefined}
                  required
                  readOnly={name === 'customerReference' && Boolean(customer)}
                  onChange={(event) => setValue(name, event.target.value)}
                />
              </label>
            ))}
          </div>
          <fieldset className="preferences">
            <legend>Email preferences</legend>
            <label><input type="checkbox" checked={form.birthdayEmails}
              onChange={(event) => setValue('birthdayEmails', event.target.checked)} /> Birthday emails</label>
            <label><input type="checkbox" checked={form.rewardsEmails}
              onChange={(event) => setValue('rewardsEmails', event.target.checked)} /> Rewards emails</label>
          </fieldset>
        </div>
        <footer className="modal-footer">
          <button className="button" type="button" onClick={close} disabled={busy}>Cancel</button>
          <button className="button primary" type="submit" disabled={busy}>
            {busy ? 'Saving…' : customer ? 'Save changes' : 'Add customer'}
          </button>
        </footer>
      </form>
    </Modal>
  );
}
