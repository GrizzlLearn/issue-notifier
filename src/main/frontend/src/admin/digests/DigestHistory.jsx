import React, { useState, useEffect } from 'react';
import DigestDetails from './DigestDetails';
import { getDigestHistory } from '../../api';

// При нескольких пропущенных запусках планировщик может объединить их.
// SUPERSEDED объясняет отсутствие отдельной отправки за более раннюю дату.
const outcomes = {
  QUEUED: 'В очереди', DONE: 'Завершено', RETRY: 'Ожидает повтора', FAILED: 'Автоповторы исчерпаны',
  RUNNING: 'Выполняется', SUPERSEDED: 'Объединено с более поздним запуском',
};

/**
 * Загружаем историю для выбранного правила. При смене правила результаты прежнего запроса больше не
 * относятся к открытой карточке.
 *
 * @param {Object} props Данные компонента.
 * @param props.ruleId идентификатор правила рассылки
 * @returns {React.ReactNode} история запусков правила
 */
export default function DigestHistory({ ruleId }) {
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  const [selected, setSelected] = useState(null);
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
      <div className="in-digest-history"><table className="aui">
        <caption>Плановые и ручные запуски. Время в часовом поясе браузера</caption>
        <thead><tr><th>Запуск</th><th>Последняя попытка</th><th>Попыток</th><th>Результат</th><th>Ошибок</th><th>Диагностика</th></tr></thead>
        <tbody>{rows.map(item => <React.Fragment key={item.id}>
          <tr>
            <td>{item.manual && <strong>Ручной запуск<br /></strong>}{new Date(item.scheduled).toLocaleString()}</td>
            <td>{item.attempts ? new Date(item.started).toLocaleString() : '—'}</td>
            <td>{item.attempts}</td><td>{item.manual && item.status === 'FAILED' ? 'Ошибка запуска' : outcomes[item.status] || item.status}</td><td>{item.errors}</td>
            <td>{item.status !== 'SUPERSEDED' && <button className="aui-button aui-button-link" type="button"
              onClick={() => setSelected(selected === item.id ? null : item.id)}>
              {selected === item.id ? 'Скрыть' : 'Подробнее'}
            </button>}</td>
          </tr>
          {selected === item.id && <tr><td colSpan={6}>
            <DigestDetails key={refresh} ruleId={ruleId} runId={item.id} />
          </td></tr>}
        </React.Fragment>)}</tbody>
      </table></div>}
  </details>;
}
