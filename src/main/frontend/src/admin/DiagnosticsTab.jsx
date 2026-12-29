import React from 'react';

// Список областей определяется кодом плагина. Храним подписи рядом с переключателями, чтобы при открытии
// вкладки запрашивать только значения настроек.
const LOG_AREAS = [
  ['logging.verbose', 'Все действия плагина',
    'Поднимает подробность всему плагину. Включённая, перекрывает галочки ниже.'],
  ['logging.channels', 'Каналы доставки',
    'Обращения к Mattermost, Telegram и почте: адресат, HTTP-статус и время ответа.'],
  ['logging.recipients', 'Отбор получателей и делегирование',
    'Кто попал в рассылку и по какой причине отсеян: права, личные настройки, проект, делегирование.'],
  ['logging.rest', 'Запросы из интерфейса',
    'Кто открыл настройки, что сохранил, какие справочники запрашивал.'],
  ['logging.scheduler', 'Планировщик',
    'Обработка очереди уведомлений, опрос Telegram и ответы на /start.'],
];

/**
 * Выбор области определяет, для каких операций в журнал попадут подробности.
 * Все переключатели меняют общий черновик до нажатия «Сохранить».
 *
 * @param {Object} props Данные компонента.
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @returns {React.ReactNode} параметры диагностики обработки событий
 */
export default function DiagnosticsTab({ values, setValue }) {
  // Общий режим временно включает все области. Отдельные настройки нужны снова,
  // как только администратор выключит подробное журналирование для всего плагина.
  const all = values['logging.verbose'] === 'true';
  return (
    <fieldset className="in-section">
      <legend>Логирование</legend>

      {LOG_AREAS.map(([key, label, hint]) => {
        const checked = values[key] === 'true';
        const overridden = all && key !== 'logging.verbose';
        return (
          <div key={key} className="field-group" style={{ marginBottom: 12 }}>
            <label className="in-check">
              <input
                type="checkbox"
                checked={checked}
                onChange={e => setValue(key, e.target.checked ? 'true' : 'false')}
              />
              <span>{label}</span>
            </label>
            <div className="description">
              {hint}
              {overridden && !checked ? ' Сейчас всё равно включено галочкой «Все действия плагина».' : ''}
            </div>
          </div>
        );
      })}

      <div className="description">
        Файл лога: <code>&lt;jira-home&gt;/log/issue-notifier.log</code>.
        Отправки, предупреждения и ошибки плагина записываются при любых настройках.
        Галочки включают подробности. Причины пропуска уведомлений видны в разделе «Отбор получателей и делегирование».
        Предупреждения и ошибки дополнительно дублируются в <code>atlassian-jira.log</code>.
        Тексты задач и комментариев в лог не попадают, токены маскируются.
        Применяется сразу после сохранения, перезапуск Jira не нужен.
      </div>
    </fieldset>
  );
}

