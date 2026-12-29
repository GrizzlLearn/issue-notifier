import React from 'react';

/**
 * Окружение определяет, какие преобразования имён доступны при поиске адресата.
 * Те же параметры используются при пробной отправке в Mattermost.
 *
 * @param {Object} props Данные компонента.
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @returns {React.ReactNode} форма проверки настроек доставки
 */
export default function TestingTab({ values, setValue }) {
  // До загрузки окружения используем ограничения рабочей установки. Это исключает случайное применение
  // правил стенда к обычному поиску адресата.
  const stage = values['testing.environment'] === 'stage';
  const strip = values['testing.stripPrefix'] === 'true';
  const prefix = values['testing.prefix'] || 'stg';

  // При переключении на рабочее окружение скрываем отметки стенда, сохраняя
  // их в черновике на случай обратного переключения.
  /**
   * @param key ключ настройки
   * @param label подпись переключателя
   * @returns флажок настройки с учётом доступности функции
   */
  function option(key, label) {
    return (
      <label className="in-check">
        <input type="checkbox" disabled={!stage} checked={stage && values[key] === 'true'}
               onChange={e => setValue(key, String(e.target.checked))} />
        <span>{label}</span>
      </label>
    );
  }

  return (
    <fieldset className="in-section">
      <legend>Тестирование</legend>
      <div className="field-group">
        <label htmlFor="in-environment">Текущий стенд</label>
        <select id="in-environment" className="select" value={stage ? 'stage' : 'prod'}
                onChange={e => setValue('testing.environment', e.target.value)}>
          <option value="prod">Прод</option>
          <option value="stage">Стейдж</option>
        </select>
        <div className="description">
          Выбор действует на всех пользователей этой Jira. На проде тестовые опции отключены.
          При возврате на стейдж сохранённые опции снова действуют.
        </div>
      </div>
      <div className="field-group">
        {option('testing.selfMention', 'Отправлять уведомление автору, если он упомянул себя')}
        <div className="description">Действует при создании и редактировании комментария.</div>
      </div>
      <div className="field-group">
        {option('testing.stripPrefix', 'Убирать префикс логина Jira при отправке в Mattermost')}
        <div className="description">
          <label htmlFor="in-stage-prefix">Префикс </label>
          <select id="in-stage-prefix" className="select" disabled={!stage || !strip} value={prefix}
                  onChange={e => setValue('testing.prefix', e.target.value)}>
            {['stg', 'stg-', 'stg_', 'stg.'].map(value => <option key={value}>{value}</option>)}
          </select>
          {' '}<code>{prefix}Ivan</code> → <code>ivan</code>
        </div>
        <div className="description">
          Для логинов с префиксом Mattermost ищет получателя по логину без префикса.
          В остальных случаях используется email. Почта и Telegram работают как обычно.
        </div>
      </div>
    </fieldset>
  );
}
