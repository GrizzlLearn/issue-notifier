import React, { useState } from 'react';
import SecretField from './SecretField';
import ChannelTestButton from './ChannelTestButton';

const icons = {
  EMAIL: <>
    <rect width="40" height="40" rx="9" fill="#e9f2ff" />
    <path d="M8 12H32V29H8Z M8 13L20 22L32 13" fill="none" stroke="#0052cc" strokeWidth="2" />
  </>,
  MATTERMOST: <>
    <circle cx="20" cy="20" r="19" fill="#174b80" />
    <path fill="white" d="M14 7A14 14 0 1 0 32 13A12 12 0 1 1 14 7M27 4L15 19Q13 25 21 24Z" />
  </>,
  TELEGRAM: <>
    <circle cx="20" cy="20" r="19" fill="#229ed9" />
    <path fill="white" d="M7 19L32 9L27 31L17 24L27 15L14 22Z" />
  </>,
};

/**
 * Включение канала и пробная отправка независимы. Даже у работающего канала
 * при первом открытии страницы ещё нет результата проверки в этой сессии.
 *
 * @param {Object} props Данные компонента.
 * @param props.check состояние последней проверки канала
 * @returns {React.ReactNode} индикатор результата проверки канала
 */
function CheckStatus({ check }) {
  if (!check) return <span>В этом сеансе не проверялся</span>;
  if (check.pending) return <span>Отправка…</span>;
  return (
    <span className={check.ok ? 'in-check-ok' : 'in-check-failed'}>
      {check.ok ? 'Проверка пройдена' : 'Ошибка проверки'} · {check.time}
    </span>
  );
}

/**
 * @param {Object} props Данные компонента.
 * @param props.section описание канала и полей подключения
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @param props.check состояние последней проверки канала
 * @param props.setChecks обработчик обновления результатов проверок
 * @returns {React.ReactNode} форма подключения и проверки одного канала
 */
export default function ChannelCard({ section, values, setValue, check, setChecks }) {
  const { title, channel, fields } = section;
  // Первый флажок секции отвечает за включение канала. Его ключ должен совпадать
  // с ключом <канал>.enabled, по которому AdminApp проверяет форму.
  const enabledKey = fields.find(field => field.type === 'checkbox').key;
  const enabled = values[enabledKey] === 'true';
  const [open, setOpen] = useState(false);
  return (
    <section className="in-channel" aria-label={title}>
      <div className="in-channel-head">
        <svg width="40" height="40" viewBox="0 0 40 40" aria-hidden="true">{icons[channel]}</svg>
        <div className="in-channel-title">
          <strong>{title}</strong>
          <div>{channel === 'EMAIL' ? 'Почтовый сервер Jira' : 'Бот ' + title}</div>
        </div>
        <div className="in-channel-status" role="status"><CheckStatus check={check} /></div>
        <button type="button" className="in-channel-switch" role="switch"
                aria-label={title} aria-checked={enabled}
                onClick={() => setValue(enabledKey, String(!enabled))}>
          {enabled ? 'Включён' : 'Выключен'}
        </button>
      </div>
      <button type="button" className="in-channel-expand" aria-expanded={open}
              aria-controls={'in-details-' + channel} onClick={() => setOpen(!open)}>
        {channel === 'EMAIL' ? 'Проверка отправки' : 'Настройки и проверка'}
      </button>
      <div id={'in-details-' + channel} hidden={!open} className="in-channel-details">
        {fields.filter(field => field.type !== 'checkbox').map(field => (
          <div key={field.key} className="field-group">
            {field.isSetKey ? (
              <SecretField field={field} values={values} setValue={setValue} />
            ) : (
              <>
                <label className="label" htmlFor={field.key}>{field.label}</label>
                <input id={field.key} className="text" type={field.type}
                       value={values[field.key] || ''} placeholder={field.placeholder}
                       onChange={e => setValue(field.key, e.target.value)} />
              </>
            )}
          </div>
        ))}
        <ChannelTestButton section={section} values={values} check={check} setChecks={setChecks} />
      </div>
    </section>
  );
}
