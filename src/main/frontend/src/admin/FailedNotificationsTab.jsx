import React, { useEffect, useState } from 'react';
import { getFailedNotifications, retryFailedNotification, discardFailedNotification, getIntakeDiagnostics } from '../api';

/**
 * @param value время события или null, если оно неизвестно
 * @returns локальная дата и время или прочерк для отсутствующей даты
 */
const time = value => value == null ? '—' : new Date(value).toLocaleString('ru-RU');

/**
 * Пустая страница ещё не означает, что очередь закончилась. Если сервер вернул
 * границу следующей страницы, пользователь может продолжить просмотр.
 *
 * @param {Object} props Данные компонента.
 * @param props.items элементы текущей страницы списка
 * @param props.nextBeforeId граница следующей страницы или null в конце списка
 * @param props.onRetry обработчик запроса повторной доставки
 * @param props.onDiscard обработчик удаления записи из очереди
 * @param props.retrying идентификатор записи, для которой выполняется запрос
 * @param props.allJobs показывать ли всю очередь
 * @returns {React.ReactNode} таблица заданий с доступными операциями
 */
export function FailedNotificationsTable({ items, nextBeforeId, onRetry, onDiscard, retrying, allJobs = false }) {
  if (items.length === 0 && allJobs) return <p>{nextBeforeId == null
    ? 'Нет доступных заданий в очереди.' : 'На этой странице нет доступных заданий.'}</p>;
  if (items.length === 0) return <p>{nextBeforeId != null
    ? 'На этой странице нет доступных событий с ошибками.'
    : 'Нет доступных для просмотра ошибок отправки.'}</p>;
  return (
    <div style={{ overflowX: 'auto' }}>
      <table className="aui">
        <thead><tr>
          <th scope="col">Задача</th><th scope="col">Событие и контекст</th>
          <th scope="col">Статус</th><th scope="col">Ошибок</th>
          <th scope="col">Следующая попытка</th><th scope="col">Последняя ошибка</th><th scope="col">Действия</th>
        </tr></thead>
        <tbody>{items.map(item => (
          <tr key={item.id}>
            <td><div className="description">№{item.id}</div>{item.issueUrl
              ? <a href={item.issueUrl}>{item.issueKey || item.issueId}</a>
              : item.issueKey || item.issueId || '—'}</td>
            <td>
              {item.event}
              <div className="description">{item.context}</div>
              {item.commentPreview && (
                <div style={{ marginTop: 4, maxWidth: '48ch', overflowWrap: 'anywhere' }}>
                  {item.commentPreview}
                </div>
              )}
            </td>
            <td>{item.quarantinedAt != null
              ? <span className="aui-lozenge aui-lozenge-error">Карантин</span>
              : item.attempts > 0
                ? <span className="aui-lozenge aui-lozenge-moved">Ожидает повтора</span>
                : <span className="aui-lozenge aui-lozenge-current">В очереди</span>}</td>
            <td>{item.attempts}</td>
            <td>{item.retryPending ? 'Ручной повтор запланирован' : item.quarantinedAt != null ? 'Карантин: автоматический повтор остановлен' : time(item.nextAttemptAt)}</td>
            <td style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
              {item.lastFailedAt && <div className="description">{time(item.lastFailedAt)}</div>}
              {item.error || '—'}
            </td>
            <td>
              {(item.quarantinedAt == null || item.retryableQuarantine) && (
                <button type="button" className="aui-button" disabled={item.retryPending || !onRetry || retrying != null || !item.issueId}
                        onClick={() => onRetry(item.id)}>{retrying === item.id ? 'Запуск…' : 'Отправить сейчас'}</button>
              )}
              {item.quarantinedAt != null && (
                <button type="button" className="aui-button" disabled={!onDiscard || retrying != null}
                        onClick={() => onDiscard(item.id)}>Удалить из карантина</button>
              )}
            </td>
          </tr>
        ))}</tbody>
      </table>
    </div>
  );
}

/**
 * Одна таблица обслуживает два режима просмотра — всю очередь и только ошибки.
 * Для каждого запроса важны режим, граница страницы и видимость вкладки браузера.
 *
 * @returns {React.ReactNode} вкладка управления очередью уведомлений
 */
export default function FailedNotificationsTab() {
  const [visible, setVisible] = useState(() => !document.hidden);
  useEffect(() => {
    const changed = () => setVisible(!document.hidden);
    document.addEventListener('visibilitychange', changed);
    changed();
    return () => document.removeEventListener('visibilitychange', changed);
  }, []);

  const [intakeError, setIntakeError] = useState(null);
  const [intake, setIntake] = useState(null);
  const [onlyErrors, setOnlyErrors] = useState(false);
  const [pages, setPages] = useState([null]);
  const [refresh, setRefresh] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [loading, setLoading] = useState(true);
  const [retrying, setRetrying] = useState(null);
  const [message, setMessage] = useState(null);
  // Храним границы посещённых страниц. Новые записи в начале очереди сдвигают
  // номера строк, поэтому при возврате ориентируемся на идентификаторы.
  const beforeId = pages[pages.length - 1];

  useEffect(() => {
    if (!visible) return undefined;
    const controller = new AbortController();
    setIntakeError(null);
    getIntakeDiagnostics(controller.signal).then(result => { if (!controller.signal.aborted) setIntake(result); }).catch(() => { if (!controller.signal.aborted) setIntakeError("Диагностика приёма событий недоступна."); });
    getFailedNotifications(beforeId, controller.signal, !onlyErrors)
      .then(result => { if (!controller.signal.aborted) { setData(result); setError(null); } })
      .catch(e => { if (!controller.signal.aborted) setError(e.message); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [beforeId, refresh, onlyErrors, visible]);

  useEffect(() => {
    // Автообновление нужно только на первой странице. При просмотре истории
    // и ручной обработке ошибок оставляем текущий список на месте.
    if (!visible || loading || error || retrying != null || beforeId != null) return undefined;
    const timer = setTimeout(() => setRefresh(value => value + 1), 10000);
    return () => clearTimeout(timer);
  }, [loading, error, retrying, beforeId, data, visible]);

  // Сервер подтверждает только приём заявки. Результат доставки проверяем после обновления списка
  // очереди.
  /**
   * @param id идентификатор задания очереди
   * @returns {Promise<void>} завершается после обработки запроса на повтор
   */
  async function retry(id) {
    setRetrying(id); setError(null); setMessage(null);
    try {
      await retryFailedNotification(id);
      setMessage(`Задание №${id} запланировано на повтор. После успешной обработки оно исчезнет из очереди.`);
      setRefresh(value => value + 1);
    } catch (e) {
      setError(e.message);
    } finally {
      setRetrying(null);
    }
  }

  // Удаление прекращает все дальнейшие попытки. Пока администратор не подтвердил действие, сохраняем
  // список и сообщения на экране.
  /**
   * @param id идентификатор задания очереди
   * @returns {Promise<void>} завершается после удаления задания
   */
  async function discard(id) {
    if (!window.confirm('Удалить событие из карантина? Неотправленные уведомления будут потеряны.')) return;
    setRetrying(id); setError(null); setMessage(null);
    try {
      await discardFailedNotification(id);
      setMessage('Событие удалено из карантина.');
      setRefresh(value => value + 1);
    } catch (e) { setError(e.message); }
    finally { setRetrying(null); }
  }

  // При смене режима меняется состав выборки. Возвращаемся к началу, поскольку границы прежних страниц
  // больше не действуют.
  function refreshNewest() {
    setLoading(true);
    setError(null);
    setMessage(null);
    setData(null);
    setPages([null]);
    setRefresh(value => value + 1);
  }

  return (
    <div>
      {intakeError && <p className="aui-message aui-message-warning">{intakeError}</p>}
      {intake?.failures > 0 && <p className="aui-message aui-message-error">Ошибок приёма событий на этом экземпляре плагина: {intake.failures}.
        Последняя: {time(intake.lastFailedAt)} — {intake.lastError}. Эти события не попали в очередь и автоматически не восстанавливаются.
        Счётчик действует с {time(intake.startedAt)} и сбрасывается при перезапуске.</p>}
      <p>Одно задание может включать несколько получателей и каналов. При ручном запуске уже подтверждённые отправки в каналы пропускаются.
        После успешной обработки задание исчезает из списка. После 10 ошибок автоматические повторы останавливаются.
        Задание можно запустить вручную, если его данные не повреждены.</p>
      <div style={{ display: 'flex', alignItems: 'center', gap: 16, margin: '16px 0', flexWrap: 'wrap' }}>
        <button type="button" className="aui-button" disabled={loading || retrying != null}
                onClick={refreshNewest}>Обновить</button>
        <label className="in-check">
          <input type="checkbox" checked={onlyErrors} disabled={retrying != null}
                 onChange={e => { setOnlyErrors(e.target.checked); refreshNewest(); }} />
          <span>Только с ошибками</span>
        </label>
        {beforeId == null && !error && <span className="description">Обновление каждые 10 секунд, пока вкладка видна</span>}
      </div>
      <div aria-live="polite" aria-busy={loading}>
        {message && <p className="aui-message aui-message-success">{message}</p>}
        {loading && <p>Загрузка…</p>}
        {error && <p className="aui-message aui-message-error">{error}</p>}
        {!loading && data && <FailedNotificationsTable allJobs={!onlyErrors} items={data.items} nextBeforeId={data.nextBeforeId} onRetry={retry} onDiscard={discard} retrying={retrying} />}
      </div>
      <div style={{ marginTop: 12, display: 'flex', gap: 8 }}>
        <button type="button" className="aui-button" disabled={loading || retrying != null || pages.length === 1}
                onClick={() => { setLoading(true); setData(null); setPages(previous => previous.slice(0, -1)); }}>Назад</button>
        <button type="button" className="aui-button"
                disabled={loading || retrying != null || data?.nextBeforeId == null}
                onClick={() => { setLoading(true); setData(null); setPages(previous => [...previous, data.nextBeforeId]); }}>Далее</button>
      </div>
    </div>
  );
}
