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

// После перенаправления на страницу входа Jira может вернуть 200 и HTML.
// Для чтения ждём JSON, а для операций без тела сверяем код с контрактом метода.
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

// Для обычной загрузки данных возвращаем разобранное тело. Методы, которым нужны заголовки, работают с ответом напрямую.
async function getJson(path, signal) {
  return (await request(path, { signal })).json();
}

// Обе вкладки личных настроек начинают с одной версии параметров доставки и наблюдения.
export function getUserSettings(signal) {
  return getJson('/user/settings', signal);
}

// Сервер принимает весь черновик и отвечает без тела. Снимок для сравнения остаётся у формы.
export async function saveUserSettings(data) {
  await request('/user/settings', { expected: 204, method: 'PUT', data });
}

// Замещение загружается отдельно от каналов. Его доступность определяет, показывать ли вкладку.
export function getDelegation(signal) {
  return getJson('/user/delegation', signal);
}

// Список заместителей и срок действия отправляем вместе как одно правило.
export async function saveDelegation(data) {
  await request('/user/delegation', { expected: 204, method: 'PUT', data });
}

// Удаляем правило целиком, включая срок действия. Остальные личные настройки сохраняются.
export async function removeDelegation() {
  await request('/user/delegation', { expected: 204, method: 'DELETE' });
}

// Пикеры пропускают HTTP-ошибки, но сетевые ошибки и отмена запроса доходят до вызывающего.
async function resolveLabel(type, key, signal) {
  const resp = await fetch(`${apiBase()}/${type}/${encodeURIComponent(key)}`, { credentials: 'same-origin', signal });
  return resp.ok ? (await resp.json()).label : null;
}

// В настройках хранится ключ проекта. Для отображения выбранного значения запрашиваем его название.
export function resolveProject(key, signal) {
  return resolveLabel('projects', key, signal);
}

// Сохранённый ключ заместителя нужен для записи правила, а отображаемое имя — для поля выбора.
export function resolveUser(key, signal) {
  return resolveLabel('users', key, signal);
}

// Получаем исходные значения общей формы. Контексты проектов загружаются со своей версией.
export function getAdminSettings(signal) {
  return getJson('/admin/settings', signal);
}

// Если контексты не изменились, достаточно отправить только изменения общих настроек.
export async function saveAdminSettings(data) {
  await request('/admin/settings', { expected: 204, method: 'PUT', data });
}

// Контекстам нужен Response: вместе с телом читаем ETag для защиты от перезаписи.
export async function getContexts(signal) {
  const resp = await request('/admin/contexts', { signal });
  return { contexts: await resp.json(), etag: resp.headers.get('ETag') };
}

// Версия в If-Match относится к загруженному снимку. После записи берём и контексты,
// и новую версию из одного ответа, чтобы между ними не попала чужая правка.
export async function saveContexts(contexts, etag, settings = {}) {
  const resp = await request('/admin/settings/configuration', {
    method: 'PUT', data: { contexts, settings }, headers: { 'If-Match': etag },
  });
  return { contexts: await resp.json(), etag: resp.headers.get('ETag') };
}

// Проверяем будущий список доступа из формы, чтобы оценить число пользователей без Chat ID до сохранения.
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

// Без границы запрашиваем свежие записи. Для следующих страниц передаём идентификатор из предыдущего ответа.
export function getFailedNotifications(beforeId, signal, queue = false) {
  const query = beforeId == null ? '' : `?beforeId=${encodeURIComponent(beforeId)}`;
  return getJson(`/admin/failed-notifications${queue ? '/queue' : ''}${query}`, signal);
}

// Код 202 подтверждает приём заявки на повтор. Доставка выполняется позднее.
export async function retryFailedNotification(id) {
  await request(`/admin/failed-notifications/${encodeURIComponent(id)}/retry`, { expected: 202, method: 'POST' });
}

// После удаления из карантина сервер возвращает 204 без обновлённого списка.
export async function discardFailedNotification(id) {
  await request(`/admin/failed-notifications/${encodeURIComponent(id)}/discard`, { expected: 204, method: 'POST' });
}
// Историю запрашиваем по идентификатору правила. Название и расписание могут измениться.
export function getDigestHistory(ruleId, signal) {
  return getJson('/admin/digest-history/' + encodeURIComponent(ruleId), signal);
}

// Статистика приёма событий запрашивается отдельно от текущей страницы очереди.
export function getIntakeDiagnostics(signal) {
  return getJson('/admin/intake-diagnostics', signal);
}

// Для следующей страницы сохраняем поисковую строку и меняем смещение.
export function findUsers(query, offset, signal) {
  return getJson('/users/admin/directory?' + new URLSearchParams({ query, offset }), signal);
}

// Для каждого выбранного пользователя передаём отдельный параметр key, как ожидает справочник.
export function userProfiles(keys, signal) {
  const params = new URLSearchParams();
  keys.forEach(key => params.append('key', key));
  return getJson('/users/admin/directory?' + params, signal);
}

// Пункт меню может остаться на давно открытой странице после отзыва доступа.
// Открываем окно только после явного подтверждения сервера.
export async function canOpenSettings() {
  try {
    const response = await fetch(apiBase() + '/user/settings/access', { cache: 'no-store' });
    return response.status === 204;
  } catch {
    return false;
  }
}

function digestRunPath(ruleId, runId) {
  return '/admin/digest-history/' + encodeURIComponent(ruleId) + '/' + encodeURIComponent(runId);
}

export function getDigestDeliveries(ruleId, runId, signal) {
  return getJson(digestRunPath(ruleId, runId) + '/deliveries', signal);
}

export function explainDigestIssue(ruleId, runId, key, signal) {
  return getJson(digestRunPath(ruleId, runId) + '/explain?issue=' + encodeURIComponent(key), signal);
}

export async function retryDigestDelivery(ruleId, runId, failureId) {
  await request(digestRunPath(ruleId, runId) + '/retry/' + encodeURIComponent(failureId),
    { method: 'POST', data: {}, expected: 204 });
}

export async function previewDigest(data, signal) {
  return (await request('/admin/digest-history/preview', { method: 'POST', data, signal })).json();
}

export async function launchDigest(id, personal, channels, etag) {
  const path = '/admin/digest-history/' + encodeURIComponent(id) + '/launch';
  await request(path + '?personal=' + personal + '&channels=' + channels,
    { method: 'POST', data: {}, headers: { 'If-Match': etag }, expected: 202 });
}
