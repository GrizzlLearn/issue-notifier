import React from 'react';
import { hintStyle } from '../adminData';
import TemplateHelp, { placeholderText } from './TemplateHelp';

const titles = { MATTERMOST: 'Mattermost', TELEGRAM: 'Telegram', EMAIL: 'Email (тело письма — разметка HTML)' };

/**
 * Учитываем несохранённые изменения на вкладке каналов. Скрытие редактора
 * не должно удалять уже настроенный текст отключённого канала.
 *
 * @param action описание действия и его каналов
 * @param settings настройки, действующие для выбранных каналов
 * @returns доступные каналы доставки с учётом настроек
 */
export function activeChannels(action, settings) {
  return action.channels.filter(ch => settings[ch.channel.toLowerCase() + '.enabled'] === 'true');
}

/**
 * Одна форма обслуживает действия и личные сводки. Состав параметров и шаблонов определяется выбранным
 * типом сообщения.
 *
 * @param {Object} props Данные компонента.
 * @param props.action описание действия и его каналов
 * @param props.channels каналы, участвующие в операции
 * @param props.prefix начало ключа настройки шаблона
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @param props.errors ошибки проверки по ключам полей
 * @param props.readOnly доступен ли шаблон только для чтения
 * @param props.digest используется ли поле в настройках рассылки
 * @returns {React.ReactNode} поля шаблонов для включённых каналов
 */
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
        /**
         * @param key ключ шаблона
         * @param label подпись поля
         * @param rows высота поля в строках
         * @returns поле редактирования шаблона
         */
        function field(key, label, rows) {
          const id = prefix + '-' + key;
          const props = {
            id, value: values[key] || '', readOnly,
            onChange: readOnly ? undefined : e => setValue(key, e.target.value),
            'aria-invalid': Boolean(errors[key]),
          };
          return (
            <>
              <div className="in-example-row in-template-label">
                <label className="label" htmlFor={id}>{label}</label>
                {key === (ch.subjectKey || ch.templateKey) && (
                  <TemplateHelp action={action} ch={ch} values={values} setValue={readOnly ? null : setValue} />
                )}
              </div>
              {rows ? <textarea {...props} className="textarea" rows={rows} /> : (
                <input {...props} className="text" type="text" placeholder={ch.subjectDefault}
                       aria-label="Тема письма" style={{ width: '100%', marginBottom: 6 }} />
              )}
              {errors[key] && <div className="in-field-error">{errors[key]}</div>}
            </>
          );
        }
        const keys = [ch.templateKey, ch.templateKeyNoText].filter(Boolean);
        const filled = keys.filter(key => values[key]?.trim()).length;
        const invalid = keys.some(key => errors[key]) || errors[ch.subjectKey];
        const status = invalid ? 'Проверьте поля' : filled === keys.length ? 'Настроен'
          : filled ? 'Настроен частично' : required ? 'Не заполнен' : 'Отправка отключена';
        return (
          <details key={ch.templateKey} className="field-group in-template-channel"
                   open={Boolean(required || invalid || channels.length === 1)}>
            <summary>
              <span><strong>{title}</strong>{required && ' (обязательный канал)'}</span>
              <span className="in-template-status">{status}</span>
            </summary>
            {ch.subjectKey && (
              <>
                {field(ch.subjectKey, 'Тема письма')}
                <div style={hintStyle}>Тема письма. Если оставить поле пустым, тема будет «{ch.subjectDefault}».</div>
              </>
            )}
            {field(ch.templateKey, ch.templateKeyNoText ? 'С текстом комментария' : 'Шаблон сообщения', 3)}
            {ch.templateKeyNoText && (
              <>
                {field(ch.templateKeyNoText, 'Без текста комментария', 2)}
                <div style={hintStyle}>
                  Этот вариант используется, если текст скрыт настройками или правами доступа.
                  Переменная {'{comment}'} остаётся пустой.
                </div>
              </>
            )}
          </details>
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
