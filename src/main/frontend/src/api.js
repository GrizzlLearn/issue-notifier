/**
 * @returns путь к REST API плагина с учётом контекстного пути Jira
 */
export const apiBase = () => {
  const ctx = window.AJS ? AJS.contextPath() : '';
  return `${ctx}/rest/issue-notifier/1`;
};

const mutationHeaders = {
  'Content-Type': 'application/json',
  'X-Atlassian-Token': 'no-check',
};

/**
 * В ответе REST ожидаем поле error. После истечения сессии Jira может вернуть страницу входа, поэтому не
 * выводим тело ответа без проверки.
 *
 * @param resp ответ сервера до проверки кода HTTP
 * @returns {Promise} успешный ответ сервера
 */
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
    if (text.trimStart().startsWith('<') || text.length > 300) message = '';
  }
  throw new Error(message || resp.statusText || 'Ошибка запроса');
}

/**
 * После перенаправления на страницу входа Jira может вернуть 200 и HTML.
 * Для чтения ждём JSON, а для операций без тела сверяем код с контрактом метода.
 *
 * @param path путь ресурса относительно корня REST API плагина
 * @param {Object} options Параметры запроса.
 * @param options.method метод HTTP, по умолчанию GET
 * @param options.data данные для передачи в запросе
 * @param options.headers дополнительные заголовки запроса
 * @param options.signal сигнал отмены запроса при смене данных или закрытии формы
 * @param options.expected ожидаемый код успешного ответа, по умолчанию 200
 * @returns {Promise} ответ с ожидаемым кодом HTTP
 */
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

/**
 * Для обычного чтения достаточно разобранного JSON. Методы сохранения контекстов дополнительно читают
 * ETag, поэтому получают исходный ответ.
 *
 * @param path путь ресурса относительно корня REST API плагина
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} данные ответа после разбора JSON
 */
async function getJson(path, signal) {
  return (await request(path, { signal })).json();
}

/**
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} личные настройки текущего пользователя
 */
export function getUserSettings(signal) {
  return getJson('/user/settings', signal);
}

/**
 * @param data личные настройки пользователя
 * @returns {Promise<void>} подтверждение сохранения личных настроек
 */
export async function saveUserSettings(data) {
  await request('/user/settings', { expected: 204, method: 'PUT', data });
}

/**
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} действующие параметры делегирования
 */
export function getDelegation(signal) {
  return getJson('/user/delegation', signal);
}

/**
 * @param data выбранные заместители и срок делегирования
 * @returns {Promise<void>} подтверждение сохранения делегирования
 */
export async function saveDelegation(data) {
  await request('/user/delegation', { expected: 204, method: 'PUT', data });
}

/**
 * @returns {Promise<void>} подтверждение отмены делегирования
 */
export async function removeDelegation() {
  await request('/user/delegation', { expected: 204, method: 'DELETE' });
}

/**
 * Если запись недоступна, поле выбора может показать сохранённый ключ. Сетевой сбой и отмену запроса
 * передаём вызывающему коду для отдельной обработки.
 *
 * @param type раздел справочника Jira для поиска подписи
 * @param key ключ элемента
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} подпись из справочника или null при неуспешном ответе
 */
async function resolveLabel(type, key, signal) {
  const resp = await fetch(`${apiBase()}/${type}/${encodeURIComponent(key)}`, { credentials: 'same-origin', signal });
  return resp.ok ? (await resp.json()).label : null;
}

/**
 * @param key ключ проекта Jira
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} название проекта или null при неуспешном ответе
 */
export function resolveProject(key, signal) {
  return resolveLabel('projects', key, signal);
}

/**
 * @param key постоянный ключ пользователя Jira
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} имя пользователя или null при неуспешном ответе
 */
export function resolveUser(key, signal) {
  return resolveLabel('users', key, signal);
}

/**
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} общие настройки плагина
 */
export function getAdminSettings(signal) {
  return getJson('/admin/settings', signal);
}

/**
 * @param data изменения общих настроек
 * @returns {Promise<void>} подтверждение сохранения общих настроек
 */
export async function saveAdminSettings(data) {
  await request('/admin/settings', { expected: 204, method: 'PUT', data });
}

/**
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} контексты проектов и версия конфигурации из ETag
 */
export async function getContexts(signal) {
  const resp = await request('/admin/contexts', { signal });
  return { contexts: await resp.json(), etag: resp.headers.get('ETag') };
}

/**
 * Версия в If-Match относится к загруженному снимку. После записи берём и контексты,
 * и новую версию из одного ответа, чтобы между ними не попала чужая правка.
 *
 * @param contexts контексты проектов в текущей конфигурации
 * @param etag версия конфигурации для проверки конкурентных изменений
 * @param settings общие настройки, сохраняемые вместе с контекстами
 * @returns {Promise} сохранённые контексты и новая версия конфигурации
 */
export async function saveContexts(contexts, etag, settings = {}) {
  const resp = await request('/admin/settings/configuration', {
    method: 'PUT', data: { contexts, settings }, headers: { 'If-Match': etag },
  });
  return { contexts: await resp.json(), etag: resp.headers.get('ETag') };
}

/**
 * Передаём текущий список доступа из формы. Так администратор увидит, скольким пользователям ещё нужен
 * идентификатор чата, до сохранения изменений.
 *
 * @param all проверять ли всех пользователей
 * @param keys ключи пользователей для запроса
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} сведения о привязке пользователей к Telegram
 */
export async function telegramCoverage(all, keys, signal) {
  const response = await request('/users/admin/telegram-coverage', {
    method: 'POST', signal, data: { 'access.all': all, 'access.userKeys': keys },
  });
  return response.json();
}

/**
 * @param channel проверяемый способ доставки
 * @param settings настройки, действующие для выбранных каналов
 * @param recipientType способ поиска получателя тестового сообщения
 * @param recipient адрес или ключ получателя для выбранного способа поиска
 * @returns {Promise} сообщение сервера о результате проверки канала
 */
export async function testChannel(channel, settings, recipientType, recipient) {
  const resp = await request('/admin/settings/test', {
    method: 'POST', data: { channel, settings, recipientType, recipient },
  });
  return (await resp.json()).message;
}

/**
 * Без границы сервер возвращает последние записи. Для продолжения берём идентификатор из ответа, чтобы
 * новые задания не сдвинули страницы.
 *
 * @param beforeId верхняя граница страницы без самой граничной записи
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @param queue запрашивать ли очередь целиком, включая задания без ошибок
 * @returns {Promise} страница заданий с указателем на следующую страницу
 */
export function getFailedNotifications(beforeId, signal, queue = false) {
  const query = beforeId == null ? '' : `?beforeId=${encodeURIComponent(beforeId)}`;
  return getJson(`/admin/failed-notifications${queue ? '/queue' : ''}${query}`, signal);
}

/**
 * HTTP 202 подтверждает только приём заявки. Результат отправки появится в очереди после обработки
 * задания.
 *
 * @param id идентификатор записи очереди
 * @returns {Promise<void>} подтверждение приёма заявки на повтор
 */
export async function retryFailedNotification(id) {
  await request(`/admin/failed-notifications/${encodeURIComponent(id)}/retry`, { expected: 202, method: 'POST' });
}

/**
 * @param id идентификатор записи очереди
 * @returns {Promise<void>} подтверждение удаления задания из очереди
 */
export async function discardFailedNotification(id) {
  await request(`/admin/failed-notifications/${encodeURIComponent(id)}/discard`, { expected: 204, method: 'POST' });
}
/**
 * Название и расписание можно изменить. Запрашиваем историю по постоянному идентификатору, чтобы
 * сохранить связь с прежними запусками.
 *
 * @param ruleId идентификатор правила рассылки
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} история запусков выбранного правила
 */
export function getDigestHistory(ruleId, signal) {
  return getJson('/admin/digest-history/' + encodeURIComponent(ruleId), signal);
}

/**
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} данные диагностики приёма событий Jira
 */
export function getIntakeDiagnostics(signal) {
  return getJson('/admin/intake-diagnostics', signal);
}

/**
 * @param query строка поиска пользователей
 * @param offset число уже просмотренных результатов поиска
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} страница пользователей, отвечающих запросу
 */
export function findUsers(query, offset, signal) {
  return getJson('/users/admin/directory?' + new URLSearchParams({ query, offset }), signal);
}

/**
 * @param keys ключи пользователей для запроса
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} профили пользователей по выбранным ключам
 */
export function userProfiles(keys, signal) {
  const params = new URLSearchParams();
  keys.forEach(key => params.append('key', key));
  return getJson('/users/admin/directory?' + params, signal);
}

/**
 * Пункт меню может остаться на давно открытой странице после отзыва доступа.
 * Открываем окно только после явного подтверждения сервера.
 *
 * @returns {Promise} true при ответе 204 и false при отказе или ошибке связи
 */
export async function canOpenSettings() {
  try {
    const response = await fetch(apiBase() + '/user/settings/access', { cache: 'no-store' });
    return response.status === 204;
  } catch {
    return false;
  }
}

/**
 * Ключ запуска может содержать дату и разделители. Кодируем идентификаторы по отдельности, чтобы
 * каждый занял ровно один сегмент пути.
 *
 * @param ruleId идентификатор правила рассылки
 * @param runId идентификатор запуска в истории правила
 * @returns относительный путь к данным выбранного запуска
 */
function digestRunPath(ruleId, runId) {
  return '/admin/digest-history/' + encodeURIComponent(ruleId) + '/' + encodeURIComponent(runId);
}

/**
 * @param ruleId идентификатор правила рассылки
 * @param runId идентификатор запуска в истории правила
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} сведения о доставках в рамках запуска
 */
export function getDigestDeliveries(ruleId, runId, signal) {
  return getJson(digestRunPath(ruleId, runId) + '/deliveries', signal);
}

/**
 * @param ruleId идентификатор правила рассылки
 * @param runId идентификатор запуска в истории правила
 * @param key ключ проверяемой задачи Jira
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} объяснение результата отбора задачи
 */
export function explainDigestIssue(ruleId, runId, key, signal) {
  return getJson(digestRunPath(ruleId, runId) + '/explain?issue=' + encodeURIComponent(key), signal);
}

/**
 * Передаём только идентификатор сбоя в пределах запуска. Сервер восстановит адресата и список
 * неподтверждённых задач из журнала.
 *
 * @param ruleId идентификатор правила рассылки
 * @param runId идентификатор запуска в истории правила
 * @param failureId идентификатор неудачной доставки в этом запуске
 * @returns {Promise<void>} подтверждение приёма заявки на повтор одной доставки
 */
export async function retryDigestDelivery(ruleId, runId, failureId) {
  await request(digestRunPath(ruleId, runId) + '/retry/' + encodeURIComponent(failureId),
    { method: 'POST', data: {}, expected: 204 });
}

/**
 * @param data параметры пробного расчёта рассылки
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} результат отбора задач и примеры сообщений без отправки
 */
export async function previewDigest(data, signal) {
  return (await request('/admin/digest-history/preview', { method: 'POST', data, signal })).json();
}

/**
 * Связываем запуск с версией формы, которую проверил администратор. Ответ 202 означает приём задания,
 * а результат доставки появится в истории.
 *
 * @param id идентификатор запускаемого правила
 * @param personal отправлять ли личные сообщения
 * @param channels отправлять ли сообщения в общие каналы
 * @param etag версия конфигурации для проверки конкурентных изменений
 * @returns {Promise<void>} подтверждение приёма задания планировщиком
 */
export async function launchDigest(id, personal, channels, etag) {
  const path = '/admin/digest-history/' + encodeURIComponent(id) + '/launch';
  await request(path + '?personal=' + personal + '&channels=' + channels,
    { method: 'POST', data: {}, headers: { 'If-Match': etag }, expected: 202 });
}
