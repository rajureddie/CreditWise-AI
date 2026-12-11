const businessMonth = new Intl.DateTimeFormat('sv-SE', {
  year: 'numeric', month: '2-digit', timeZone: 'Asia/Kolkata',
});
const prettyMonth = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric', timeZone: 'UTC' });

export function currentCampaignMonth() {
  return businessMonth.format(new Date());
}

export function campaignMonthName(month) {
  return prettyMonth.format(new Date(`${month}-01T00:00:00Z`));
}
