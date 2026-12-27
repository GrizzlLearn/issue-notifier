import React, { useState, useEffect } from 'react';
import { getDigestHistory } from '../../api';

// При нескольких пропущенных запусках планировщик может объединить их.
// SUPERSEDED объясняет отсутствие отдельной отправки за более раннюю дату.
const outcomes = {
  DONE: 'Завершено', RETRY: 'Ожидает повтора', FAILED: 'Попытки исчерпаны',
  RUNNING: 'Выполняется', SUPERSEDED: 'Объединено с более поздним запуском',
};

/** Загружает историю запусков выбранного правила. */
export default function DigestHistory({ ruleId }) {
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  const [refresh, setRefresh] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setError('');
    getDigestHistory(ruleId, controller.signal)
      .then(data => { if (!controller.signal.aborted) setRows(data); })
      .catch(e => { if (!controller.signal.aborted) setError(e.message); });
    return () => controller.abort();
  }, [ruleId, refresh]);
  return <details>
    <summary>История запусков за 30 дней</summary>
    <button type="button" className="aui-button" onClick={() => setRefresh(n => n + 1)}>Обновить</button>
    {error ? <p role="alert">{error}</p> : !rows ? <p>Загрузка…</p> : !rows.length ? <p>Запусков пока нет.</p> :
      <table className="aui">
        <caption>Время в часовом поясе браузера</caption>
        <thead><tr><th>По расписанию</th><th>Последняя попытка</th><th>Попыток</th><th>Результат</th><th>Ошибок</th></tr></thead>
        <tbody>{rows.map(item => <tr key={item.scheduled}>
          <td>{new Date(item.scheduled).toLocaleString()}</td>
          <td>{item.attempts ? new Date(item.started).toLocaleString() : '—'}</td>
          <td>{item.attempts}</td><td>{outcomes[item.status] || item.status}</td><td>{item.errors}</td>
        </tr>)}</tbody>
      </table>}
  </details>;
}
