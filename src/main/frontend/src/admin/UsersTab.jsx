import React, { useEffect, useMemo, useState } from 'react';
import { findUsers, userProfiles } from '../api';

const PAGE = 20;
const ROW_HEIGHT = 68;

/**
 * Высота списка соответствует всем пользователям, но в разметке держим только
 * небольшой участок вокруг текущей позиции прокрутки.
 *
 * @param {Object} props Данные компонента.
 * @param props.selected выбранные элементы
 * @param props.users пользователи для отображения в колонке
 * @param props.query строка поиска пользователей
 * @param props.onQuery обработчик изменения поискового запроса
 * @param props.onMove обработчик переноса пользователя между списками
 * @param props.status состояние загрузки списка
 * @param props.more доступны ли следующие результаты поиска
 * @param props.atLimit достигнут ли предел выбора пользователей
 * @param props.onMore обработчик загрузки следующей страницы
 * @returns {React.ReactNode} список пользователей с поиском и переносом
 */
function UserColumn({ selected, users, query, onQuery, onMove, status, more, atLimit, onMore }) {
  const [scroll, setScroll] = useState(0);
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

/**
 * Список доступа хранит ключи. Для показа имён отдельно загружаем профили выбранных
 * пользователей и результаты поиска кандидатов.
 *
 * @param {Object} props Данные компонента.
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @returns {React.ReactNode} вкладка управления доступом пользователей
 */
export default function UsersTab({ values, setValue }) {
  const all = values['access.all'] === 'true';
  const list = values['access.userKeys'] || '';
  // При первой установке флаг ещё отсутствует. У старых установок при этом
  // уже может быть открыт доступ всем или сохранён список пользователей.
  const off = values['access.disabled'] === 'true'
    || (values['access.disabled'] == null && !all && !list.trim());
  const mode = off ? 'off' : all ? 'all' : 'selected';
  // Список ключей сохраняем при смене режима, чтобы после временного отключения
  // администратору не пришлось заново выбирать пользователей.
  /**
   * @param next новый режим доступа пользователей
   */
  function changeMode(next) {
    setValue('access.disabled', String(next === 'off'));
    setValue('access.all', String(next === 'all'));
  }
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
    if (mode !== 'selected') return undefined;
    const controller = new AbortController();
    // Выбранные пользователи могут отсутствовать на текущей странице поиска.
    // Загружаем их профили отдельно и только для ещё неизвестных ключей.
    const missing = list.split('\n').filter(key => key && !profiles.has(key));
    setError(missing.length ? 'Загрузка…' : '');
    // Имена уже выбранных пользователей запрашиваем порциями, чтобы длинный список
    // ключей не превращался в один большой адрес запроса.
    /**
     * @returns {Promise<void>} завершается после загрузки данных для отображения
     */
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
  }, [list, mode]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (mode !== 'selected') return undefined;
    const controller = new AbortController();
    setStatus('Загрузка…');
    const timer = setTimeout(async () => {
      try {
        const page = await findUsers(query.trim(), offset, controller.signal);
        if (controller.signal.aborted) return;
        setResults(previous => {
          // При новом поиске начинаем список заново. При подгрузке объединяем страницы
          // по ключу Jira, чтобы один пользователь не появился дважды.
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
  }, [query, offset, mode, retry]);

  // При добавлении запоминаем найденный профиль. Имя останется в правой колонке,
  // даже когда следующий поиск заменит результаты в левой.
  /**
   * @param user пользователь, которого переносят между списками
   */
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
  const selected = useMemo(() => [...keys].map(key => profiles.get(key) || {
    value: key, label: profiles.has(key) ? 'Профиль недоступен' : 'Профиль не загружен', username: key,
  })
    .filter(user => user && (!term || (user.label + ' ' + user.username).toLowerCase().includes(term))),
  [keys, profiles, term]);
  const available = results.filter(user => !keys.has(user.value));

  return (
    <fieldset className="in-section in-user-access">
      <legend>Доступ к уведомлениям</legend>
      <p>Выберите, кто может открывать настройки и получать уведомления, включая делегированные.</p>
      {[
        ['all', 'Включить для всех'],
        ['selected', 'Только выбранные пользователи'],
        ['off', 'Выключено для всех'],
      ].map(([value, title]) => (
        <label className="in-check" key={value}>
          <input type="radio" name="in-access-mode" value={value} checked={mode === value}
                 onChange={() => changeMode(value)} />
          <span>{title}</span>
        </label>
      ))}
      {off ? <p>Уведомления и рассылки отключены для всех. Список выбранных пользователей и личные настройки сохраняются.</p>
        : all ? <p>Доступ открыт всем активным пользователям Jira. Список выбранных пользователей сохранится.</p> :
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
