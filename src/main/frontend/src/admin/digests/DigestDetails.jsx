import React, { useEffect, useState } from 'react';
import { getDigestDeliveries, retryDigestDelivery } from '../../api';
import DigestIssueCheck from './DigestIssueCheck';

const channels = { EMAIL: 'Email', TELEGRAM: 'Telegram', MATTERMOST: 'Mattermost' };

function target(row) {
  const channel = /^mm-(channel|name):/.test(row.recipient);
  const name = row.recipient.replace(/^mm-(channel|name):/, '');
  return (channel ? 'Канал ' : 'Пользователь ') + name + ' · ' + (channels[row.channel] || row.channel);
}

/** Подтверждённые части и сбои отображаются отдельно, в том числе после ручного повтора. */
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
