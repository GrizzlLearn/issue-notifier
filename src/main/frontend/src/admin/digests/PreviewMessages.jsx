import React, { useState } from 'react';

/**
 * @param item сообщение из предварительного просмотра
 * @returns текст сообщения без разметки канала
 */
function readable(item) {
  if (item.channel === 'MATTERMOST') return item.text.replace(/\*\*([^*\n]+)\*\*/g, '$1');
  return item.text.replace(/<br\s*\/?>/gi, '\n').replace(/<\/(p|li|div)>/gi, '\n')
    .replace(/<[^>]+>/g, '').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
}

/**
 * Текст шаблона и данные задач могут содержать HTML. Выводим их как текст, чтобы браузер не выполнял
 * разметку и не загружал внешние ресурсы.
 *
 * @param {Object} props Данные компонента.
 * @param props.data результат предварительного просмотра рассылки
 * @returns {React.ReactNode} примеры сообщений по результатам отбора задач
 */
export default function PreviewMessages({ data }) {
  const [source, setSource] = useState(false);
  const [index, select] = useState(0);
  const [copy, setCopy] = useState('');
  const { messages, total, selected, excluded, warnings } = data;
  const item = messages[index];
  return <>
    <p><strong>Найдено {total} · К отправке {selected} · Исключено {total - selected}</strong></p>
    <p>Получателей {data.recipients} · Каналов Mattermost {data.channels}</p>
    {warnings.map(text => <p role="alert" key={text}>{text}</p>)}
    {item && <>
      <div className="in-digest-tools">
        <label htmlFor="digest-target">Сообщение</label>
        <select id="digest-target" className="select" value={index} onChange={e => { select(Number(e.target.value)); setCopy(''); }}>
          {messages.map((m, i) => <option key={i} value={i}>
            {i + 1}. {m.target.startsWith('mm-channel:') ? 'Канал ' : ''}{m.label} · {m.channel}
          </option>)}
        </select>
      </div>
      {item.title && <strong>{item.title}</strong>}
      <label className="in-check"><input type="checkbox" checked={source}
        onChange={e => setSource(e.target.checked)} />Исходный текст</label>
      <pre className="in-digest-message">{source ? item.text : readable(item)}</pre>
      <div className="in-digest-tools">
        <span>Задач {item.count} · Символов {item.text.length}{item.channel !== 'EMAIL' && ' из ' + item.limit}</span>
        <button type="button" className="aui-button" onClick={async () => {
          try { await navigator.clipboard.writeText(item.text); setCopy('Скопировано'); }
          catch { setCopy('Выделите и скопируйте текст вручную.'); }
        }}>Копировать исходный текст</button>
        <span role="status">{copy}</span>
      </div>
    </>}
    {excluded.length > 0 && <details><summary>Исключённые задачи ({excluded.length} из {total - selected})</summary>
      <ul>{excluded.map(row => <li key={row.key}>{row.key} — {row.reason}</li>)}</ul>
    </details>}
  </>;
}
