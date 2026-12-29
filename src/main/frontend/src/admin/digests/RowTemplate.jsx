import React from 'react';

const standard = '{key} {summary} — {url}';
const fields = {
  key: 'Ключ', url: 'Ссылка Jira или портала', summary: 'Заголовок', status: 'Статус',
  assignee: 'Исполнитель', reporter: 'Автор', project: 'Название проекта', priority: 'Приоритет',
  duedate: 'Срок исполнения', updated: 'Последнее обновление', days_in_status: 'Полных суток в статусе',
};

/**
 * Формат строки задачи общий для всех способов доставки. Обрамление списка задаёт отдельный шаблон
 * каждого канала.
 *
 * @param {Object} props Данные компонента.
 * @param props.rule параметры правила рассылки
 * @param props.patch обработчик изменения отдельных полей правила
 * @returns {React.ReactNode} редактор строки задачи в сводке
 */
export default function RowTemplate({ rule, patch }) {
  const value = rule.rowTemplate ?? standard;
  const invalid = !value.trim() || /[{}]/.test(value.replace(/\{(\w+)}/g,
    (token, key) => Object.hasOwn(fields, key) ? '' : token));
  return <details className="in-section">
    <summary><strong>Формат задач</strong></summary>
    <div className="in-digest-tools">
      <label htmlFor="digest-row">Шаблон строки задачи</label>
      <button type="button" className="aui-button aui-button-link" onClick={() => patch({ rowTemplate: standard })}>
        Вернуть стандартный шаблон</button>
    </div>
    <input id="digest-row" className="text long-field" value={value} aria-invalid={invalid}
      onChange={e => patch({ rowTemplate: e.target.value })} />
    {invalid && <p className="in-field-error">Заполните строку и проверьте названия переменных.</p>}
    <p className="description">Определяет каждую строку в <code>{'{list_of_tasks}'}</code>. Пустые поля заменяются на «—».</p>
    <details className="in-template-guide">
      <summary>Переменные и примеры</summary>
      <dl>{Object.entries(fields).map(([key, title]) =>
        <React.Fragment key={key}><dt><code>{'{' + key + '}'}</code></dt><dd>{title}</dd></React.Fragment>)}</dl>
      {['{key} · {summary} ({status}) — {url}', '{key} · {assignee} · до {duedate} — {url}'].map(example =>
        <div className="in-digest-tools" key={example}><code>{example}</code>
          <button type="button" className="aui-button" onClick={() => patch({ rowTemplate: example })}>Применить</button></div>)}
    </details>
  </details>;
}
