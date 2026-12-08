import React, { useEffect, useState } from 'react';
import { ChevronDown, ChevronLeft, ChevronRight, Mail, RefreshCw, Ticket } from 'lucide-react';
import { listCampaignOutput, redeemVoucher } from './api';
import { formatInr } from './Transactions';

const deliveryStatuses = {
  QUEUED: ['Queued', 'neutral'],
  SIMULATED: ['Test only', 'neutral'],
  SMTP_ACCEPTED: ['Accepted by Gmail', 'positive'],
  RECORDED: ['Recorded (legacy)', 'neutral'],
  SENDING: ['Sending', 'neutral'],
  REJECTED: ['Recipient rejected', 'negative'],
  UNCONFIRMED: ['Needs review', 'warning'],
};
const campaignMonth = new Intl.DateTimeFormat('en-IN', { month: 'short', year: 'numeric', timeZone: 'UTC' });

function MessageList({ rows, loading }) {
  if (!rows.length) return <p className="activity-empty">{loading ? 'Loading messages…' : 'No campaign messages yet.'}</p>;
  return <ul className="delivery-list">{rows.map((row) => {
    const [label, tone] = deliveryStatuses[row.deliveryStatus] || deliveryStatuses[row.deliveredAt ? 'RECORDED' : 'QUEUED'];
    return <li key={row.id}>
      <details>
        <summary>
          <span className="message-icon"><Mail size={17} strokeWidth={1.7} aria-hidden="true" /></span>
          <span className="message-label"><strong>{row.subject}</strong><span>{row.recipient} · {row.kind === 'BIRTHDAY' ? 'Birthday email' : 'Voucher email'}</span></span>
          <time dateTime={row.campaignMonth}>{campaignMonth.format(new Date(`${row.campaignMonth}-01T00:00:00Z`))}</time>
          <span className={`pill ${tone}`}>{label}</span>
          <ChevronDown className="message-chevron" size={17} aria-hidden="true" />
        </summary>
        <p className="inbox-message">{row.body}</p>
      </details>
    </li>;
  })}</ul>;
}

export default function CampaignOutput({ resource }) {
  const inbox = resource === 'inbox';
  const [page, setPage] = useState(0);
  const [revision, setRevision] = useState(0);
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [redeeming, setRedeeming] = useState(null);
  const [notice, setNotice] = useState('');

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    listCampaignOutput(resource, page, controller.signal).then((result) => {
      setData(result);
    }).catch((failure) => {
      if (!controller.signal.aborted) setError(failure.message);
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [resource, page, revision]);

  function refresh() {
    setError('');
    setRevision((value) => value + 1);
  }

  async function redeem(id) {
    setRedeeming(id);
    setError('');
    setNotice('');
    try {
      await redeemVoucher(id);
      setNotice('Demo voucher redeemed.');
      refresh();
    } catch (failure) {
      setError(failure.message);
    } finally {
      setRedeeming(null);
    }
  }

  const rows = data?.rows || [];
  return (
    <>
      <section className="page-heading">
        <div><h1>{inbox ? 'Email history' : 'Demo vouchers'}</h1>
          <p>{inbox ? 'Campaign messages, recipients, and delivery status.' : 'Issued rewards, expiration dates, and redemptions.'}</p></div>
        <button className="button" onClick={refresh} disabled={loading}><RefreshCw size={16} /> Refresh</button>
      </section>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      {notice && <p className="notice notice-success" role="status">{notice}</p>}
      <section className="directory" aria-label={inbox ? 'Messages' : 'Issued vouchers'} aria-busy={loading}>
        {inbox ? <>
          <div className="directory-header message-toolbar"><h2>Messages</h2>{data?.deliveryMode &&
            <span className="delivery-mode"><i className={data.deliveryMode === 'GMAIL' ? 'live' : ''} aria-hidden="true" />
              {data.deliveryMode === 'GMAIL' ? 'Live Gmail' : 'Test mode · simulated emails'}</span>}
          </div>
          <MessageList rows={rows} loading={loading} />
        </> : <div className="table-scroll"><table>
            <thead><tr><th>Campaign</th><th>Customer</th><th>Voucher</th><th>Expires on</th><th>Status</th><th>Action</th></tr></thead>
            <tbody>{rows.map((row) => (
              <tr key={row.id}><td>{row.campaignMonth}</td><td><strong>{row.name}</strong><span className="person-email">{row.customerReference}</span></td>
                <td><strong className="voucher-amount"><Ticket size={15} aria-hidden="true" />{formatInr.format(row.amount)}</strong>
                  <span className="person-email reference voucher-code">{row.code}</span></td>
                <td>{row.expiresOn}</td><td><span className={`pill ${row.status === 'ACTIVE' ? 'positive' : 'neutral'}`}>{row.status.toLowerCase()}</span></td>
                <td>{row.status === 'ACTIVE' && <button className="button" onClick={() => redeem(row.id)} disabled={redeeming !== null || loading}>
                  {redeeming === row.id ? 'Redeeming…' : 'Redeem demo voucher'}</button>}</td>
              </tr>
            ))}{!rows.length && <tr><td colSpan="6" className="empty-state">{loading ? 'Loading vouchers…' : 'No campaign vouchers yet.'}</td></tr>}</tbody>
        </table></div>}
        <div className="directory-footer"><span>Page {page + 1}</span><div className="pagination">
          <button className="icon-button" aria-label="Previous page" disabled={loading || page === 0} onClick={() => setPage(page - 1)}><ChevronLeft size={18} /></button>
          <button className="icon-button" aria-label="Next page" disabled={loading || !data?.hasMore} onClick={() => setPage(page + 1)}><ChevronRight size={18} /></button>
        </div></div>
      </section>
    </>
  );
}
