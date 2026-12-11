const customersUrl = '/api/customers';

export const templateUrl = `${customersUrl}/imports/template`;
export const transactionTemplateUrl = '/api/transactions/imports/template';

async function request(path, options) {
  let response;
  try {
    response = await fetch(path, options);
  } catch (error) {
    if (error.name === 'AbortError') throw error;
    throw new Error('Could not reach the CreditWise service. Check that Spring Boot is running.');
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    const error = new Error(body.message || 'The request could not be completed. Please try again.');
    error.issues = body.issues || [];
    error.status = response.status;
    throw error;
  }
  if (response.status === 204) return;
  if (!response.headers.get('content-type')?.includes('json')) {
    throw new Error('The CreditWise backend did not return application data.');
  }
  return response.json();
}

export function listCustomers(query, page, signal) {
  const params = new URLSearchParams({ q: query, page, size: 10 });
  return request(`${customersUrl}?${params}`, { signal });
}

export function saveCustomer(customer, form) {
  const { customerReference, ...details } = form;
  return request(customer ? `${customersUrl}/${customer.id}` : customersUrl, {
    method: customer ? 'PUT' : 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(customer ? details : { customerReference, details }),
  });
}

export function importCsv(resource, action, file) {
  const body = new FormData();
  body.append('file', file);
  return request(`/api/${resource}/imports/${action}`, { method: 'POST', body });
}

export function listTransactions(query, page, signal) {
  const params = new URLSearchParams({ q: query, page, size: 10 });
  return request(`/api/transactions?${params}`, { signal });
}

export function addTransaction(transaction) {
  return request('/api/transactions', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(transaction),
  });
}

export function previewCampaign(month, signal) {
  return request(`/api/campaigns/preview?${new URLSearchParams({ month })}`, { signal });
}

export function campaignHistory(signal) {
  return request('/api/campaigns/runs', { signal });
}

export function campaignWorkflowPreview(month, signal) {
  return request(`/api/campaigns/workflows/preview?${new URLSearchParams({ month })}`, { signal });
}

export function campaignWorkflowHistory(signal) {
  return request('/api/campaigns/workflows/runs', { signal });
}

export function runCampaignWorkflow(month, workflow) {
  return request(`/api/campaigns/workflows/${workflow}/runs?${new URLSearchParams({ month })}`, { method: 'POST' });
}

export function listCampaignOutput(resource, page, signal) {
  return request(`/api/campaigns/${resource}?${new URLSearchParams({ page })}`, { signal });
}

export function redeemVoucher(id) {
  return request(`/api/campaigns/vouchers/${id}/redeem`, { method: 'POST' });
}

export function agentConfiguration(signal) {
  return request('/api/campaigns/agent/configuration', { signal });
}

export function agentActivity(signal) {
  return request('/api/campaigns/agent/activity', { signal });
}

export function sendChatMessage(messages, signal, agenticMode, conversationId) {
  return request('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ messages, agenticMode, conversationId }),
    signal,
  });
}

export function previewChatImport(resource, file, conversationId, signal) {
  const body = new FormData();
  body.append('file', file);
  body.append('conversationId', conversationId);
  return request(`/api/chat/imports/${resource}/preview`, { method: 'POST', body, signal });
}

export function clearChatConversation(id) {
  return request(`/api/chat/conversations/${id}`, { method: 'DELETE' });
}

export function confirmChatAction(id, agents) {
  return request(`/api/chat/actions/${id}/confirm`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ agents }),
  });
}

export function cancelChatAction(id) {
  return request(`/api/chat/actions/${id}`, { method: 'DELETE' });
}
