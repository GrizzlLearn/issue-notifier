import React, { useRef, useState } from 'react';

/**
 * Проверяем весь вставленный список до добавления каналов. Если один элемент неверен, оставляем исходный
 * текст для исправления.
 *
 * @param names уже добавленные имена и идентификаторы каналов
 * @param text введённые имена или идентификаторы каналов
 * @returns результат добавления уникальных каналов или описание ошибки ввода
 */
export function addChannels(names, text) {
  const values = text.split(/[,;\r\n]+/).map(s => s.trim()).filter(Boolean);
  if (!values.length) return { error: 'Введите системное имя или ID канала.' };
  const invalid = values.find(value => !/^[a-zA-Z0-9._-]+$/.test(value));
  if (invalid) return { error: 'Проверьте имя или ID канала «' + invalid + '». Укажите его без пробелов и адреса сайта.' };
  const next = [...new Set([...names, ...values])];
  if (next.length === names.length) return { error: values.length === 1 ? 'Канал уже добавлен.' : 'Эти каналы уже добавлены.' };
  return { next };
}

/**
 * Храним ввод отдельно от добавленных каналов. Для замены сохранённого имени нужно удалить его из списка
 * и добавить новое.
 *
 * @param {Object} props Данные компонента.
 * @param props.id идентификатор элемента
 * @param props.names уже добавленные имена и идентификаторы каналов
 * @param props.change обработчик изменения списка каналов
 * @param props.label подпись поля
 * @returns {React.ReactNode} редактор списка каналов Mattermost
 */
export default function ChannelNames({ id, names = [], change, label }) {
  const input = useRef(null);
  const [draft, setDraft] = useState('');
  const [error, setError] = useState('');

  /**
   * @param text текст для добавления в список каналов
   */
  function add(text) {
    const result = addChannels(names, text);
    setError(result.error || '');
    if (result.next) {
      change(result.next);
      setDraft('');
    } else {
      setDraft(text.replace(/[\r\n]+/g, ', '));
    }
    input.current.focus();
  }

  return <div className="in-digest-field">
    <label className="label" htmlFor={id}>{label}</label>
    <div className="in-channel-entry">
      <div className="in-channel-tokens">
        {names.map(name => <span className="in-chip" key={name}>
          <span>{name}</span>
          <button type="button" className="in-chip-remove" aria-label={'Удалить канал ' + name}
            onClick={() => {
              change(names.filter(item => item !== name));
              setError('');
              input.current.focus();
            }}>×</button>
        </span>)}
        <input ref={input} type="text" id={id} value={draft} placeholder="Например, jira_alerts"
          autoComplete="off" spellCheck={false} aria-invalid={!!error}
          onChange={event => { setDraft(event.target.value); setError(''); }}
          onKeyDown={event => {
            if (event.nativeEvent.isComposing || event.key !== 'Enter') return;
            event.preventDefault();
            add(draft);
          }}
          onPaste={event => {
            const text = event.clipboardData.getData('text');
            if (!/[,;\r\n]/.test(text)) return;
            event.preventDefault();
            const { selectionStart, selectionEnd } = event.currentTarget;
            add(draft.slice(0, selectionStart) + text + draft.slice(selectionEnd));
          }} />
      </div>
      <button type="button" className="aui-button" disabled={!draft.trim()} onClick={() => add(draft)}>Добавить</button>
    </div>
    {draft.trim() && !error && <span className="description">Канал ещё не добавлен. Нажмите Enter или «Добавить».</span>}
    {error && <div role="alert" className="in-field-error">{error}</div>}
    {!draft.trim() && <span className="description">Введите системное имя или ID канала и нажмите Enter или «Добавить». Добавьте бота в каждый канал.</span>}
  </div>;
}
