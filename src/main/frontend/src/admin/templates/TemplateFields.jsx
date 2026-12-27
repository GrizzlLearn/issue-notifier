import React from 'react';
import { hintStyle } from '../adminData';
import TemplateHelp, { placeholderText } from './TemplateHelp';

const titles = { MATTERMOST: 'Mattermost', TELEGRAM: 'Telegram', EMAIL: 'Email (тело письма — разметка HTML)' };

// Учитываем несохранённые изменения на вкладке каналов. Скрытие редактора
// не должно удалять уже настроенный текст отключённого канала.
export function activeChannels(action, settings) {
  return action.channels.filter(ch => settings[ch.channel.toLowerCase() + '.enabled'] === 'true');
}

/** Общая форма шаблонов действий и персональных рассылок. */
export default function TemplateFields({ action, channels, prefix, values, setValue, errors = {}, readOnly = false, digest = false }) {
  if (!channels.length) {
    return <p>Нет активных каналов. Включите нужные способы доставки на вкладке «Каналы».</p>;
  }
  return (
    <>
      {channels.length < action.channels.length && (
        <p>Чтобы настроить отправку через другие каналы, включите их на вкладке «Каналы».</p>
      )}
      {channels.map(ch => {
        const title = titles[ch.channel] || ch.channel;
        const required = values['delivery.requiredChannel'] === ch.channel;
        // Все варианты текста используют один редактор. По ключу находим значение и ошибку
        // именно этого поля, даже если у канала есть ещё тема и вариант без цитаты.
        function field(key, label, rows) {
          // Один ключ шаблона встречается в нескольких контекстах. Префикс связывает
          // подпись с полем именно в этой форме.
          // Один шаблон может отображаться в нескольких контекстах на одной странице.
          // Префикс связывает подпись с полем именно в этой форме.
          const id = prefix + '-' + key;
          const props = {
            id, value: values[key] || '', readOnly,
            onChange: readOnly ? undefined : e => setValue(key, e.target.value),
            'aria-invalid': Boolean(errors[key]),
          };
          return (
            <>
              <div className="in-example-row">
                <label className="label" htmlFor={id}>
                  {label}
                  {required && key === (ch.subjectKey || ch.templateKey) &&
                    <span className="in-check-note"> (обязательный канал)</span>}
                </label>
                <TemplateHelp action={action} ch={ch} values={values} setValue={readOnly ? null : setValue} />
              </div>
              {rows ? <textarea {...props} className="textarea" rows={rows} /> : (
                <input {...props} className="text" type="text" placeholder={ch.subjectDefault}
                       aria-label="Тема письма" style={{ width: '100%', marginBottom: 6 }} />
              )}
              {errors[key] && <div className="in-field-error">{errors[key]}</div>}
            </>
          );
        }
        return (
          <div key={ch.templateKey} className="field-group" style={{ marginBottom: 12 }}>
            {ch.subjectKey && (
              <>
                {field(ch.subjectKey, title)}
                <div style={hintStyle}>Тема письма. Если оставить поле пустым, тема будет «{ch.subjectDefault}».</div>
              </>
            )}
            {field(ch.templateKey, ch.subjectKey ? 'Шаблон сообщения' : title, 3)}
            {ch.templateKeyNoText && (
              <>
                {field(ch.templateKeyNoText, title + ' — без текста комментария', 2)}
                <div style={hintStyle}>
                  Этот вариант используется, если текст скрыт настройками или правами доступа.
                  Переменная {'{comment}'} остаётся пустой.
                </div>
              </>
            )}
          </div>
        );
      })}
      <div style={hintStyle}>
        {digest ? 'Список задач со ссылками задаётся переменной {list_of_tasks}. Пустой шаблон отключает дополнительный канал.'
          : 'Шаблоны и тема письма действуют только в этом контексте.'}
        {' Доступные переменные: '}{action.placeholders.map(placeholderText).join(', ')}
      </div>
    </>
  );
}
