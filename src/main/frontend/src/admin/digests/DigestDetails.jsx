import React, { useEffect, useState } from 'react';
import { getDigestDeliveries, retryDigestDelivery } from '../../api';
import DigestIssueCheck from './DigestIssueCheck';

const channels = { EMAIL: 'Email', TELEGRAM: 'Telegram', MATTERMOST: 'Mattermost' };

/**
 * @param row запись о доставке из журнала запуска
 * @returns подпись получателя со способом доставки
 */
function target(row) {
  const channel = /^mm-(channel|name):/.test(row.recipient);
  const name = row.recipient.replace(/^mm-(channel|name):/, '');
  return (channel ? 'Канал ' : 'Пользователь ') + name + ' · ' + (channels[row.channel] || row.channel);
}

/**
 * Показываем подтверждения отдельно от ошибок. Успешная ручная попытка не должна скрывать причину
 * исходного сбоя.
 *
 * @param {Object} props Данные компонента.
 * @param props.rows записи о доставке для выбранного запуска
 * @param props.retry обработчик повтора отдельной доставки
 * @param props.busy признак выполнения запроса
 * @returns {React.ReactNode} список доставок с возможностью повтора
 */
export function DeliveryList({ rows, retry, busy }) {
  if (!rows.length) return <p>Записей об отправке нет.</p>;
  return <div className="in-digest-deliveries">
    {rows.map((row, i) => <div key={i} className="in-digest-delivery-row">
      <div>
        <strong>{target(row)}</strong>
        <div>{row.time ? new Date(row.time).toLocaleString() : 'Время не записано'}</div>
      </div>
      <div>
        {row.status === 'SENT' ? 'Отправлено задач: ' + row.count :
          row.status === 'RECOVERED' ? 'Ошибка устранена повторной отправкой' :
            <><span className="in-field-error">{row.reason}</span><div>Не доставлено задач: {row.count}</div></>}
      </div>
      {row.failureId > 0 && <button type="button" className="aui-button" disabled={!!busy}
        onClick={() => retry(row)}>{busy === row.failureId ? 'Отправка…' : 'Повторить'}</button>}
    </div>)}
  </div>;
}

/**
 * @param {Object} props Данные компонента.
 * @param props.ruleId идентификатор правила рассылки
 * @param props.runId идентификатор запуска в истории правила
 * @returns {React.ReactNode} подробности выбранного запуска
 */
export default function DigestDetails({ ruleId, runId }) {
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(null);
  const [refresh, setRefresh] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setError('');
    setRows(null);
    getDigestDeliveries(ruleId, runId, controller.signal)
      .then(data => { if (!controller.signal.aborted) setRows(data); })
      .catch(e => { if (!controller.signal.aborted) setError(e.message); });
    return () => controller.abort();
  }, [ruleId, runId, refresh]);

  /**
   * @param row запись о неудачной доставке для повтора
   * @returns {Promise<void>} завершается после обработки запроса на повтор
   */
  async function retry(row) {
    if (busy || !window.confirm(target(row) + '\nПовторить отправку только недоставленных задач? ' +
      'Плагин применит текущие сохранённые настройки и права.')) return;
    setBusy(row.failureId);
    setNotice('');
    try {
      await retryDigestDelivery(ruleId, runId, row.failureId);
      setNotice('Повторная отправка выполнена.');
    } catch (e) {
      setNotice(e.message);
    } finally {
      setRows(null);
      setBusy(null);
      setRefresh(n => n + 1);
    }
  }

  return <div className="in-digest-details">
    <DigestIssueCheck ruleId={ruleId} runId={runId} />
    <h4>Доставка по получателям и каналам</h4>
    {notice && <p role="status">{notice}</p>}
    {error ? <p role="alert">{error}</p> : !rows ? <p>Загрузка…</p> :
      <DeliveryList rows={rows} retry={retry} busy={busy} />}
  </div>;
}
