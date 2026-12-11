const storageKey = 'creditwise.chat';
const historyLimit = 60;
const importRowLimit = 150;

export function readChatHistory(storage) {
  try {
    const saved = JSON.parse(storage.getItem(storageKey));
    if (!saved?.id || !Array.isArray(saved.messages)) return null;
    return saved;
  } catch {
    return null;
  }
}

export function saveChatHistory(storage, id, messages, draft, month, confirming) {
  const latest = messages.at(-1);
  const incomplete = latest?.role === 'user';
  const finished = incomplete ? messages.slice(0, -1) : messages;
  const saved = finished.slice(-historyLimit).map(({ action, importReport, ...message }) => {
    if (action) {
      message.text = confirming
        ? 'Confirmation was in progress. Check the saved results before preparing another review.'
        : 'This review was closed when Chat reloaded. Prepare a fresh review to continue.';
      message.actionStatus = true;
    }
    if (importReport) {
      message.importReport = { ...importReport, rows: importReport.rows.slice(0, importRowLimit) };
    }
    return message;
  });
  try {
    storage.setItem(storageKey, JSON.stringify({
      id, messages: saved, draft: draft || (incomplete ? latest.text : ''), month, expiredReview: latest?.action?.id
    }));
  } catch {
    try {
      storage.removeItem(storageKey);
    } catch {
      // Chat still works when browser storage is unavailable.
    }
  }
}
