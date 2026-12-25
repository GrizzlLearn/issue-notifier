export const apiBase = () => {
  const ctx = window.AJS ? AJS.contextPath() : '';
  return `${ctx}/rest/issue-notifier/1`;
};

const mutationHeaders = {
  'Content-Type': 'application/json',
  'X-Atlassian-Token': 'no-check',
};

// Бэкенд отдаёт ошибки как {"error":"..."} — показываем текст, а не сырой JSON.
// При истёкшей сессии Jira возвращает HTML логин-страницы: её в баннер пускать нельзя.
async function checkOk(resp) {
  if (resp.ok) return resp;
  if (resp.status === 401 || resp.status === 403) {
    throw new Error('Нет доступа: возможно, сессия истекла — обновите страницу.');
  }
  const text = await resp.text().catch(() => '');
  let message = text;
  try {
    message = JSON.parse(text).error || text;
  } catch (e) {
    // не JSON — оставляем как есть, но HTML-страницу целиком не показываем
    if (text.trimStart().startsWith('<') || text.length > 300) message = '';
  }
  throw new Error(message || resp.statusText || 'Ошибка запроса');
}

async function request(path, { method = 'GET', data, headers, signal, expected = 200 } = {}) {
  const response = await checkOk(await fetch(`${apiBase()}${path}`, {
    method,
    credentials: 'same-origin',
    signal,
    headers: method === 'GET' ? headers
      : method === 'DELETE' ? { 'X-Atlassian-Token': 'no-check', ...headers }
        : { ...mutationHeaders, ...headers },
    body: data === undefined ? undefined : JSON.stringify(data),
  }));
  if (response.status !== expected || (expected === 200 &&
      !/^application\/json(?:\s*;|$)/i.test(response.headers.get('Content-Type') || ''))) {
    throw new Error('Неожиданный ответ Jira. Проверьте сессию перед повтором.');
  }
  return response;
}

async function getJson(path, signal) {
  return (await request(path, { signal })).json();
}

export function getUserSettings(signal) {
  return getJson('/user/settings', signal);
}

export async function saveUserSettings(data) {
  await request('/user/settings', { expected: 204, method: 'PUT', data });
}

export function getDelegation(signal) {
  return getJson('/user/delegation', signal);
}

export async function saveDelegation(data) {
  await request('/user/delegation', { expected: 204, method: 'PUT', data });
}

export async function removeDelegation() {
  await request('/user/delegation', { expected: 204, method: 'DELETE' });
}

// Пикеры пропускают HTTP-ошибки, но сетевые ошибки и отмена запроса доходят до вызывающего.
async function resolveLabel(type, key, signal) {
  const resp = await fetch(`${apiBase()}/${type}/${encodeURIComponent(key)}`, { credentials: 'same-origin', signal });
  return resp.ok ? (await resp.json()).label : null;
}

export function resolveProject(key, signal) {
  return resolveLabel('projects', key, signal);
}

export function resolveUser(key, signal) {
  return resolveLabel('users', key, signal);
}

export function getAdminSettings(signal) {
  return getJson('/admin/settings', signal);
}

export async function saveAdminSettings(data) {
  await request('/admin/settings', { expected: 204, method: 'PUT', data });
}

// Контекстам нужен Response: вместе с телом читаем ETag для защиты от перезаписи.
export async function getContexts(signal) {
  const resp = await request('/admin/contexts', { signal });
  return { contexts: await resp.json(), etag: resp.headers.get('ETag') };
}

export async function saveContexts(contexts, etag, settings = {}) {
  const resp = await request('/admin/settings/configuration', {
    method: 'PUT', data: { contexts, settings }, headers: { 'If-Match': etag },
  });
  return { contexts: await resp.json(), etag: resp.headers.get('ETag') };
}

export async function telegramCoverage(all, keys, signal) {
  const response = await request('/users/admin/telegram-coverage', {
    method: 'POST', signal, data: { 'access.all': all, 'access.userKeys': keys },
  });
  return response.json();
}

// Проверка использует несохранённые значения формы.
export async function testChannel(channel, settings, recipientType, recipient) {
  const resp = await request('/admin/settings/test', {
    method: 'POST', data: { channel, settings, recipientType, recipient },
  });
  return (await resp.json()).message;
}

export function getFailedNotifications(beforeId, signal, queue = false) {
  const query = beforeId == null ? '' : `?beforeId=${encodeURIComponent(beforeId)}`;
  return getJson(`/admin/failed-notifications${queue ? '/queue' : ''}${query}`, signal);
}

export async function retryFailedNotification(id) {
  await request(`/admin/failed-notifications/${encodeURIComponent(id)}/retry`, { expected: 202, method: 'POST' });
}

export async function discardFailedNotification(id) {
  await request(`/admin/failed-notifications/${encodeURIComponent(id)}/discard`, { expected: 204, method: 'POST' });
}
export function getDigestHistory(ruleId, signal) {
  return getJson('/admin/digest-history/' + encodeURIComponent(ruleId), signal);
}

export function getIntakeDiagnostics(signal) {
  return getJson('/admin/intake-diagnostics', signal);
}

export function findUsers(query, offset, signal) {
  return getJson('/users/admin/directory?' + new URLSearchParams({ query, offset }), signal);
}

export function userProfiles(keys, signal) {
  const params = new URLSearchParams();
  keys.forEach(key => params.append('key', key));
  return getJson('/users/admin/directory?' + params, signal);
}

export async function canOpenSettings() {
  try {
    const response = await fetch(apiBase() + '/user/settings/access', { cache: 'no-store' });
    return response.status === 204;
  } catch {
    return false;
  }
}
