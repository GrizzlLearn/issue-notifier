import React, { useEffect, useState } from 'react';
import { telegramCoverage, testChannel } from '../api';
import { hintStyle } from './adminData';

export const SECTIONS = [
  {
    title: 'Email',
    channel: 'EMAIL',
    fields: [
      { key: 'email.enabled', label: 'Включить канал', type: 'checkbox' },
    ],
  },
  {
    title: 'Mattermost',
    channel: 'MATTERMOST',
    fields: [
      { key: 'mattermost.enabled', label: 'Включить канал', type: 'checkbox' },
      { key: 'mattermost.domain', label: 'URL сервера', type: 'text', placeholder: 'https://mattermost.example.com' },
      { key: 'mattermost.botId', label: 'ID бота', type: 'text', placeholder: 'abc123xyz' },
      { key: 'mattermost.token', label: 'Bearer-токен', type: 'password', isSetKey: 'mattermost.token.isSet', placeholder: '••••••••' },
    ],
  },
  {
    title: 'Telegram',
    channel: 'TELEGRAM',
    fields: [
      { key: 'telegram.enabled', label: 'Включить канал', type: 'checkbox' },
      { key: 'telegram.botUsername', label: 'Username бота', type: 'text', placeholder: 'MyJiraBot' },
      { key: 'telegram.botToken', label: 'Токен бота', type: 'password', isSetKey: 'telegram.botToken.isSet', placeholder: '123456:ABC-DEF…' },
    ],
  },
];


// Поле секрета: значение с сервера не приходит, поэтому пустое поле означает
// «оставить прежний токен». Отдельного режима редактирования нет — админ просто
// вводит новое значение поверх пустого поля.
function SecretField({ field, values, setValue }) {
  const isSet = values[field.isSetKey] === 'true';
  const typed = values[field.key] || '';

  return (
    <>
      <label className="label" htmlFor={field.key}>
        {field.label}
        <span style={{ ...hintStyle, marginLeft: 8, fontWeight: 'normal', color: isSet ? '#14892c' : '#707070' }}>
          {isSet ? '● Установлен' : '○ Не задан'}
        </span>
      </label>
      <input
        id={field.key}
        className="text"
        type="password"
        value={typed}
        placeholder={isSet ? 'Оставьте пустым, чтобы не менять' : field.placeholder}
        onChange={e => setValue(field.key, e.target.value)}
        style={{ width: '100%' }}
        autoComplete="new-password"
      />
      {isSet && typed && (
        <div style={hintStyle}>Новое значение заменит сохранённый токен после сохранения.</div>
      )}
    </>
  );
}


// Проверочная отправка канала. Отправляем значения секции прямо из формы —
// админ проверяет введённый токен до сохранения; результат приходит от бэкенда
// текстом (например, «Пользователь не найден в Mattermost»).
// Для Telegram вместо произвольной почты доступен ввод Chat ID.
const TEST_RECIPIENTS = [
  ['me', 'Мне'],
  ['user', 'Пользователю Jira'],
  ['email', 'На адрес почты'],
];

function ChannelTestButton({ section, values, check, setChecks }) {
  const busy = check?.pending;
  const [recipientType, setRecipientType] = useState('me');
  const [recipient, setRecipient] = useState('');

  async function handleClick() {
    // Правка настроек, отмена или другая проверка делают старый ответ неактуальным.
    const request = { pending: true };
    const channel = section.channel;
    setChecks(prev => ({ ...prev, [channel]: request }));
    function finish(ok, message) {
      const time = new Date().toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
      setChecks(prev => prev[channel] === request ? { ...prev, [channel]: { ok, message, time } } : prev);
    }
    try {
      const settings = Object.fromEntries(
        section.fields.filter(f => !f.isSetKey || values[f.key]).map(f => [f.key, values[f.key] || ''])
      );
      if (section.channel === 'MATTERMOST') {
        for (const key of ['testing.environment', 'testing.stripPrefix', 'testing.prefix']) {
          settings[key] = values[key];
        }
      }
      const message = await testChannel(section.channel, settings, recipientType,
        recipientType === 'me' ? '' : recipient.trim());
      finish(true, message);
    } catch (e) {
      finish(false, e.message);
    }
  }

  const variants = section.channel === 'TELEGRAM'
    ? [...TEST_RECIPIENTS.slice(0, 2), ['chatId', 'По Chat ID Telegram']]
    : TEST_RECIPIENTS;
  const needsTarget = recipientType !== 'me';

  return (
    <div className="field-group">
      <label className="label" htmlFor={`in-test-to-${section.channel}`}>Кому отправить проверку</label>
      <select
        id={`in-test-to-${section.channel}`}
        className="select"
        value={recipientType}
        disabled={busy}
        onChange={e => setRecipientType(e.target.value)}
      >
        {variants.map(([value, label]) => (
          <option key={value} value={value}>{label}</option>
        ))}
      </select>

      {needsTarget && (
        <input
          className="text"
          type={recipientType === 'email' ? 'email' : 'text'}
          disabled={busy}
          value={recipient}
          onChange={e => setRecipient(e.target.value)}
          placeholder={recipientType === 'chatId' ? 'Например, 123456789' : recipientType === 'email' ? 'qa@example.com' : 'логин или ключ пользователя Jira'}
          style={{ width: '100%', maxWidth: 320, marginTop: 6 }}
          aria-label={recipientType === 'chatId' ? 'Chat ID Telegram' : recipientType === 'email' ? 'Адрес почты' : 'Пользователь Jira'}
        />
      )}

      <div style={{ marginTop: 8 }}>
        <button type="button" className="aui-button" onClick={handleClick}
                disabled={busy || (needsTarget && !recipient.trim())}>
          {busy ? 'Отправка…' : 'Проверить'}
        </button>
        {check?.message && (
          <span className={'in-status-text ' + (check.ok ? 'is-success' : 'is-error')}>
            {check.message}
          </span>
        )}
      </div>

      <div style={hintStyle}>
        {section.channel === 'MATTERMOST'
          ? 'Для пользователя Jira учитывается префикс из вкладки «Тестирование». Email приводится к нижнему регистру. '
          : ''}
        Проверка использует текущие значения формы. Перед первым включением канала нужна успешная отправка.
      </div>
    </div>
  );
}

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

function CheckStatus({ check }) {
  if (!check) return <span>В этом сеансе не проверялся</span>;
  if (check.pending) return <span>Отправка…</span>;
  return (
    <span className={check.ok ? 'in-check-ok' : 'in-check-failed'}>
      {check.ok ? 'Проверка пройдена' : 'Ошибка проверки'} · {check.time}
    </span>
  );
}

function ChannelCard({ section, values, setValue, check, setChecks }) {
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
        <span aria-hidden="true">{open ? '▾' : '▸'}</span>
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

function TelegramCoverage({ all, keys }) {
  const [message, setMessage] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setMessage('Проверяем наличие Chat ID…');
    telegramCoverage(all, keys, controller.signal).then(({ missing }) => {
      if (!controller.signal.aborted) setMessage('Пользователей без Chat ID среди допущенных: ' + missing + '.');
    }).catch(() => {
      if (!controller.signal.aborted) setMessage('Не удалось проверить наличие Chat ID.');
    });
    return () => controller.abort();
  }, [all, keys]);
  return <p className="aui-message aui-message-warning" role="status">
    {message} Без Chat ID бот не сможет доставить уведомление.
  </p>;
}

export default function ChannelsTab({ values, setValue, checks, setChecks }) {
  const enabled = SECTIONS.filter(s => values[s.channel.toLowerCase() + '.enabled'] === 'true');
  const required = values['delivery.requiredChannel'] || '';
  return (
    <div className="in-channels">
      <div className="in-channel">
        <div className="in-channel-details">
          <label className="label" htmlFor="in-required-channel">Обязательный канал доставки</label>
          <select className="select" id="in-required-channel" disabled={!enabled.length}
                  value={enabled.some(s => s.channel === required) ? required : ''}
                  onChange={e => setValue('delivery.requiredChannel', e.target.value)}>
            <option value="" disabled>{enabled.length ? 'Выберите канал' : 'Сначала включите канал'}</option>
            {enabled.map(s => <option key={s.channel} value={s.channel}>{s.title}</option>)}
          </select>
          <p className="description">Пользователи с доступом к плагину не смогут отключить этот канал.
            Остальные каналы они выбирают сами.</p>
          {required === 'TELEGRAM' && values['access.disabled'] !== 'true' && <TelegramCoverage all={values['access.all']} keys={values['access.userKeys']} />}
        </div>
      </div>
      {SECTIONS.map(section => (
        <ChannelCard key={section.channel} section={section} values={values} setValue={setValue}
                     check={checks[section.channel]} setChecks={setChecks} />
      ))}
    </div>
  );
}
