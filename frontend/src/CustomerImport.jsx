import React, { useRef, useState } from 'react';
import { AlertCircle, CheckCircle2, ChevronLeft, ChevronRight, Download, FileSpreadsheet, UploadCloud } from 'lucide-react';
import { importCsv, templateUrl, transactionTemplateUrl } from './api';
import Modal from './Modal';

const statuses = { READY: 'Ready', ADDED: 'Added', DUPLICATE: 'Duplicate', INVALID: 'Invalid' };
const previewSize = 15;

function downloadSkipped(rows, fields, resource) {
  const cell = (value) => {
    const text = String(value);
    const safe = /^[\s\uFEFF]*[=+@-]|^[\t\r\n]/.test(text) ? `'${text}` : text;
    return `"${safe.replaceAll('"', '""')}"`;
  };
  const skipped = rows.filter((row) => row.status === 'DUPLICATE' || row.status === 'INVALID');
  const body = skipped.map((row) => [row.row, row[fields.reference], row.status, row.reason].map(cell).join(','));
  const header = `row,${fields.csvReference},status,reason`;
  const blob = new Blob([[header, ...body].join('\r\n')], { type: 'text/csv;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = `skipped-${resource}.csv`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}

const importTypes = {
  customers: { title: 'Bulk add customers', singular: 'customer', reference: 'customerReference',
    csvReference: 'customer_reference', secondary: 'name', template: templateUrl },
  transactions: { title: 'Import transactions', singular: 'transaction', reference: 'transactionReference',
    csvReference: 'transaction_reference', secondary: 'customerReference', template: transactionTemplateUrl },
};

export default function CustomerImport({ close, onImported, resource = 'customers' }) {
  const fields = importTypes[resource];
  const input = useRef(null);
  const [file, setFile] = useState(null);
  const [result, setResult] = useState(null);
  const [completed, setCompleted] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [page, setPage] = useState(0);
  const [filter, setFilter] = useState('ALL');

  function choose(next) {
    if (!next) return;
    setResult(null);
    setPage(0);
    setFilter('ALL');
    if (!next.name.toLowerCase().endsWith('.csv') || next.size > 2 * 1024 * 1024) {
      setFile(null);
      setError('Choose a CSV file of 2 MB or smaller.');
      return;
    }
    setFile(next);
    setError('');
  }

  async function run(action) {
    setBusy(true);
    setError('');
    try {
      const response = await importCsv(resource, action, file);
      setResult(response);
      setPage(0);
      setFilter('ALL');
      if (action === 'confirm') {
        setCompleted(true);
        onImported(response.added);
      }
    } catch (failure) {
      setError(failure.message);
    } finally {
      setBusy(false);
    }
  }

  const rows = result?.rows.filter((row) => filter === 'ALL' || row.status === filter) || [];
  const pageCount = Math.ceil(rows.length / previewSize);

  return (
    <Modal
      title={fields.title}
      description={completed ? 'Review the results of your import.' : `Upload a CSV and review the rows before adding ${resource}.`}
      close={close}
      busy={busy}
      wide
    >
      <div className="modal-body import-body">
        {error && <div className="notice notice-error" role="alert"><AlertCircle size={17} />{error}</div>}
        {!completed && <>
          <input ref={input} type="file" accept=".csv,text/csv" aria-label={`${fields.singular} CSV`}
            className="sr-only" tabIndex={-1} onChange={(event) => { choose(event.target.files[0]); event.target.value = ''; }} />
          <button className="dropzone" type="button" disabled={busy} onClick={() => input.current.click()}
            onDragOver={(event) => event.preventDefault()}
            onDrop={(event) => { event.preventDefault(); if (!busy) choose(event.dataTransfer.files[0]); }}>
            {file ? <FileSpreadsheet size={23} /> : <UploadCloud size={23} />}
            <strong>{file?.name || 'Choose or drop a CSV file'}</strong>
            <span>{file ? 'Click to choose a different file' : 'Up to 5,000 rows or 2 MB per file'}</span>
          </button>
          <a className="text-link" href={fields.template} download><Download size={16} /> Download CSV template</a>
        </>}
        {result && <>
          <div className="import-summary" aria-live="polite">
            <span className="pill positive"><CheckCircle2 size={14} /> {completed ? `${result.added} added` : `${result.ready} ready`}</span>
            <span className="pill warning">{result.duplicates} duplicates</span>
            <span className="pill negative">{result.invalid} invalid</span>
          </div>
          <label className="row-filter">Show rows
            <select value={filter} onChange={(event) => { setFilter(event.target.value); setPage(0); }}>
              <option value="ALL">All rows</option>
              <option value={completed ? 'ADDED' : 'READY'}>{completed ? 'Added' : 'Ready'}</option>
              <option value="DUPLICATE">Duplicates</option>
              <option value="INVALID">Invalid</option>
            </select>
          </label>
          <div className="table-scroll import-results">
            <table>
              <thead><tr><th>Row</th><th>Reference</th><th>Customer</th><th>Status</th><th>Details</th></tr></thead>
              <tbody>{rows.slice(page * previewSize, (page + 1) * previewSize).map((row) => (
                <tr key={row.row}>
                  <td>{row.row}</td><td>{row[fields.reference] || '–'}</td><td>{row[fields.secondary] || '–'}</td>
                  <td><span className={`pill ${row.status === 'DUPLICATE' ? 'warning' : row.status === 'INVALID' ? 'negative' : 'positive'}`}>
                    {statuses[row.status]}
                  </span></td><td>{row.reason || '–'}</td>
                </tr>
              ))}{!rows.length && <tr><td colSpan="5">No rows match this filter.</td></tr>}</tbody>
            </table>
          </div>
          {pageCount > 1 && <div className="import-pagination">
            <span>Page {page + 1} of {pageCount}</span>
            <button type="button" className="icon-button" aria-label="Previous import page" disabled={page === 0} onClick={() => setPage(page - 1)}><ChevronLeft size={18} /></button>
            <button type="button" className="icon-button" aria-label="Next import page" disabled={page + 1 === pageCount} onClick={() => setPage(page + 1)}><ChevronRight size={18} /></button>
          </div>}
          {completed && Boolean(result.duplicates || result.invalid) && <button className="text-link" type="button" onClick={() => downloadSkipped(result.rows, fields, resource)}>
            <Download size={16} /> Download skipped rows
          </button>}
        </>}
      </div>
      <footer className="modal-footer">
        {completed ? <button className="button primary" onClick={close}>Done</button> : <>
          <button className="button" onClick={close} disabled={busy}>Cancel</button>
          {result ? <button className="button primary" onClick={() => run('confirm')} disabled={busy || !result.ready}>
            {busy ? `Adding ${resource}…` : `Add ${result.ready} ${result.ready === 1 ? fields.singular : resource}`}
          </button> : <button className="button primary" onClick={() => run('preview')} disabled={busy || !file}>
            {busy ? 'Checking file…' : 'Preview import'}
          </button>}
        </>}
      </footer>
    </Modal>
  );
}
