import React, { useEffect, useState } from 'react';
import { findUsers, resolveUser } from '../api';

export default function UsersTab({ values, setValue }) {
  const all = values['access.all'] === 'true';
  const list = values['access.userKeys'] || '';
  const keys = list.split('\n').filter(Boolean);
  const [query, setQuery] = useState('');
  const [results, setResults] = useState([]);
  const [names, setNames] = useState({});
  const [status, setStatus] = useState('');

  useEffect(() => {
    if (all) return undefined;
    const controller = new AbortController();
    async function load() {
      for (const key of list.split('\n')) {
        if (controller.signal.aborted) return;
        if (!key || names[key]) continue;
        const label = await resolveUser(key, controller.signal).catch(() => null);
        if (!controller.signal.aborted) setNames(prev => ({ ...prev, [key]: label || key }));
      }
    }
    load();
    return () => controller.abort();
  }, [list, all]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    setResults([]);
    setStatus('');
    if (all || !query.trim()) return undefined;
    const controller = new AbortController();
    const timer = setTimeout(async () => {
      try {
        const users = await findUsers(query.trim(), controller.signal);
        if (controller.signal.aborted) return;
        setResults(users);
        if (!users.length) setStatus('Пользователи не найдены.');
      } catch (e) {
        if (!controller.signal.aborted) setStatus(e.message);
      }
    }, 250);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [query, all]);

  function add(user) {
    setNames(prev => ({ ...prev, [user.value]: user.label }));
    setValue('access.userKeys', [...keys, user.value].join('\n'));
    setQuery('');
  }

  return (
    <fieldset className="in-section">
      <legend>Доступ к уведомлениям</legend>
      <label className="in-check">
        <input type="checkbox" checked={all}
               onChange={e => setValue('access.all', String(e.target.checked))} />
        <span>Включить для всех</span>
      </label>
      {all ? <p>Все активные пользователи Jira могут открывать настройки и получать уведомления. Список сохранится.</p> : <>
        <p>Только выбранные пользователи могут открывать настройки и получать уведомления, включая делегированные.</p>
        <label htmlFor="in-user-search">Поиск по имени или логину</label>{' '}
        <input id="in-user-search" className="text" value={query} onChange={e => setQuery(e.target.value)} />
        <div role="status">{status}</div>
        {results.map(user => (
          <div key={user.value}>
            {user.label} ({user.value}){' '}
            <button type="button" className="aui-button aui-button-link" disabled={keys.includes(user.value)}
                    onClick={() => add(user)}>{keys.includes(user.value) ? 'Добавлен' : 'Добавить'}</button>
          </div>
        ))}
        <h4>Выбранные пользователи ({keys.length})</h4>
        {!keys.length && <p>Список пуст. Доступ закрыт для всех.</p>}
        {keys.map(key => (
          <div key={key}>
            {names[key] && names[key] !== key ? names[key] + ' (' + key + ')' : key}{' '}
            <button type="button" className="aui-button aui-button-link"
                    onClick={() => setValue('access.userKeys', keys.filter(k => k !== key).join('\n'))}>Удалить</button>
          </div>
        ))}
      </>}
    </fieldset>
  );
}
