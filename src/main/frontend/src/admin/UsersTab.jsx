import React, { useEffect, useMemo, useState } from 'react';
import { findUsers, userProfiles } from '../api';

const PAGE = 20;
const ROW_HEIGHT = 68;

function UserColumn({ selected, users, query, onQuery, onMove, status, more, atLimit, onMore }) {
  const [scroll, setScroll] = useState(0);
  // Ограничиваем число строк в DOM при длинном списке выбранных пользователей.
  const start = Math.min(Math.max(0, users.length - 20), Math.max(0, Math.floor(scroll / ROW_HEIGHT) - 5));
  const visible = users.slice(start, start + 20);
  const title = selected ? 'Выбранные пользователи' : 'Доступные пользователи';
  const action = selected ? 'Удалить' : 'Добавить';
  return (
    <section className="in-user-column" aria-label={title}>
      <label>
        <strong>{title} ({users.length}{more ? '+' : ''})</strong>
        <span className="in-user-search">
          <input type="search" value={query} onChange={e => { setScroll(0); onQuery(e.target.value); }}
                 placeholder={selected ? 'Поиск среди выбранных' : 'Поиск по имени или логину'} />
          <svg width="18" height="18" viewBox="0 0 20 20" fill="none" stroke="currentColor"
               strokeWidth="1.8" aria-hidden="true">
            <circle cx="8" cy="8" r="6" /><path d="M12.5 12.5L18 18" />
          </svg>
        </span>
      </label>
      <div className="in-user-scroll" key={query} onScroll={e => setScroll(e.currentTarget.scrollTop)}>
        <div aria-hidden="true" style={{ height: start * ROW_HEIGHT }} />
        {visible.map(user => {
          const name = user.label || user.username;
          const initials = name.split(/[\s._-]+/).slice(0, 2).map(part => part.charAt(0)).join('').toUpperCase();
          return (
            <button type="button" className="in-user-row" key={user.value} title={name + (user.username !== name ? " · " + user.username : "")}
                    aria-label={action + ' — ' + name + (user.username !== name ? ' ' + user.username : '')}
                    onClick={() => onMove(user)}>
              <span className="in-user-avatar" aria-hidden="true">{initials}</span>
              <span className="in-user-name">{name}
                {user.username !== name && <small>{user.username}</small>}
              </span>
              <span className="in-user-move" aria-hidden="true">{selected ? '×' : '+'}</span>
            </button>
          );
        })}
        <div aria-hidden="true" style={{ height: (users.length - start - visible.length) * ROW_HEIGHT }} />
        <div role="status">{status || (!users.length && !more && !atLimit &&
          (selected && !query ? 'Список пуст. Доступ закрыт для всех.' : 'Пользователи не найдены.'))}</div>
        {more && <button type="button" className="aui-button aui-button-link"
                         disabled={status === 'Загрузка…'} onClick={onMore}>Показать ещё</button>}
        {atLimit && <p>Поиск ограничен первыми 100 совпадениями. Уточните имя или логин.</p>}
      </div>
    </section>
  );
}

export default function UsersTab({ values, setValue }) {
  const all = values['access.all'] === 'true';
  const list = values['access.userKeys'] || '';
  const keys = useMemo(() => new Set(list.split('\n').filter(Boolean)), [list]);
  const [filter, setFilter] = useState('');
  const [query, setQuery] = useState('');
  const [offset, setOffset] = useState(0);
  const [more, setMore] = useState(false);
  const [atLimit, setAtLimit] = useState(false);
  const [retry, setRetry] = useState(0);
  const [results, setResults] = useState([]);
  const [profiles, setProfiles] = useState(new Map());
  const [error, setError] = useState('');
  const [status, setStatus] = useState('');

  useEffect(() => {
    if (all) return undefined;
    const controller = new AbortController();
    const missing = list.split('\n').filter(key => key && !profiles.has(key));
    setError(missing.length ? 'Загрузка…' : '');
    async function load() {
      while (missing.length && !controller.signal.aborted) {
        const batch = missing.splice(0, 30);
        const users = await userProfiles(batch, controller.signal);
        if (controller.signal.aborted) return;
        const byKey = new Map(users.map(user => [user.value, user]));
        setProfiles(prev => {
          const next = new Map(prev);
          batch.forEach(key => next.set(key, byKey.get(key) || null));
          return next;
        });
      }
      if (!controller.signal.aborted) setError('');
    }
    load().catch(e => { if (!controller.signal.aborted) setError(e.message); });
    return () => controller.abort();
  }, [list, all]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (all) return undefined;
    const controller = new AbortController();
    setStatus('Загрузка…');
    const timer = setTimeout(async () => {
      try {
        const page = await findUsers(query.trim(), offset, controller.signal);
        if (controller.signal.aborted) return;
        setResults(previous => {
          const merged = new Map((offset ? previous : []).map(user => [user.value, user]));
          page.items.forEach(user => merged.set(user.value, user));
          return [...merged.values()];
        });
        setMore(page.more);
        setAtLimit(page.atLimit);
        setStatus('');
      } catch (e) {
        if (!controller.signal.aborted) setStatus(e.message);
      }
    }, query && !offset ? 300 : 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [query, offset, all, retry]);

  function move(user) {
    const next = new Set(keys);
    if (next.has(user.value)) next.delete(user.value);
    else {
      next.add(user.value);
      setProfiles(prev => new Map(prev).set(user.value, user));
    }
    setValue('access.userKeys', [...next].join('\n'));
  }

  const term = filter.trim().toLowerCase();
  const selected = useMemo(() => [...keys].map(key => profiles.get(key))
    .filter(user => user && (!term || (user.label + ' ' + user.username).toLowerCase().includes(term))),
  [keys, profiles, term]);
  const available = results.filter(user => !keys.has(user.value));

  return (
    <fieldset className="in-section in-user-access">
      <legend>Доступ к уведомлениям</legend>
      <p>Выберите, кто может открывать настройки и получать уведомления, включая делегированные.</p>
      {[true, false].map(mode => (
        <label className="in-check" key={String(mode)}>
          <input type="radio" name="in-access-mode" checked={all === mode}
                 onChange={() => setValue('access.all', String(mode))} />
          <span>{mode ? 'Включить для всех' : 'Только выбранные пользователи'}</span>
        </label>
      ))}
      {all ? <p>Доступ открыт всем активным пользователям Jira. Список выбранных пользователей сохранится.</p> :
        <div className="in-user-columns">
          <UserColumn selected users={selected} query={filter} onQuery={setFilter} onMove={move} status={error} />
          <UserColumn users={available} query={query} onMove={move} status={status}
                      onQuery={text => {
                        setQuery(text);
                        setOffset(0);
                        setResults([]);
                        setMore(false);
                        setAtLimit(false);
                      }}
                      more={more} atLimit={atLimit}
                      onMore={() => status ? setRetry(n => n + 1) : setOffset(n => n + PAGE)} />
        </div>}
    </fieldset>
  );
}
