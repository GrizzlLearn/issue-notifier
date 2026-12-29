import React, { useEffect, useRef, useState } from 'react';
import { explainDigestIssue } from '../../api';

/**
 * Показываем решение планировщика на момент запуска. Правки в открытой форме не меняют сохранённую
 * причину отбора задачи.
 *
 * @param {Object} props Данные компонента.
 * @param props.ruleId идентификатор правила рассылки
 * @param props.runId идентификатор запуска в истории правила
 * @returns {React.ReactNode} форма проверки причин отбора задачи
 */
export default function DigestIssueCheck({ ruleId, runId }) {
  const [key, setKey] = useState('');
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const request = useRef(null);
  useEffect(() => () => request.current?.abort(), []);

  /**
   * @returns {Promise<void>} завершается после проверки отбора задачи
   */
  async function check() {
    if (!key.trim() || busy) return;
    const controller = new AbortController();
    request.current = controller;
    setBusy(true);
    setRows(null);
    setError('');
    try {
      const result = await explainDigestIssue(ruleId, runId, key.trim(), controller.signal);
      if (!controller.signal.aborted) setRows(result);
    } catch (e) {
      if (!controller.signal.aborted) setError(e.message);
    } finally {
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  return <section>
    <div className="in-issue-check">
      <label htmlFor={'digest-key-' + runId}><strong>Проверка задачи</strong></label>
      <div className="in-issue-query">
        <input id={'digest-key-' + runId} className="text" placeholder="Например, JRA-42" value={key}
          disabled={busy} onChange={e => { setKey(e.target.value); setRows(null); setError(''); }}
          onKeyDown={e => { if (e.key === 'Enter') { e.preventDefault(); check(); } }} />
        <button type="button" className="aui-button" disabled={busy || !key.trim()} onClick={check}>
          {busy ? 'Проверка…' : 'Проверить'}
        </button>
      </div>
    </div>
    <p className="description">Введите текущий ключ задачи. Результат покажет, как правило отработало во время запуска.</p>
    {error && <p role="alert" className="in-field-error">{error}</p>}
    {rows && <div role="status">
      {!rows.length && <p>Проверка не записана. Задача могла быть вне выбранных проектов или запуск прошёл до обновления.</p>}
      {rows.map(item => <p key={item.attempt}><strong>Попытка {item.attempt}</strong> · {new Date(item.time).toLocaleString()} — {item.decision}</p>)}
    </div>}
  </section>;
}
