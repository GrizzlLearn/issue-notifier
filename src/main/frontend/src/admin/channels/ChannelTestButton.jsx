import React, { useState } from 'react';
import { testChannel } from '../../api';
import { hintStyle } from '../adminData';

// Проверочная отправка канала. Отправляем значения секции прямо из формы —
// админ проверяет введённый токен до сохранения; результат приходит от бэкенда
// текстом (например, «Пользователь не найден в Mattermost»).
// Для Telegram вместо произвольной почты доступен ввод Chat ID.
const TEST_RECIPIENTS = [
  ['me', 'Мне'],
  ['user', 'Пользователю Jira'],
  ['email', 'На адрес почты'],
];

// Адресат нужен только для пробной отправки. Результат храним выше, чтобы его
// видели и карточка канала, и общая проверка перед сохранением.
export default function ChannelTestButton({ section, values, check, setChecks }) {
  const busy = check?.pending;
  const [recipientType, setRecipientType] = useState('me');
  const [recipient, setRecipient] = useState('');

  // Для проверки берём заполненные параметры текущего канала. Пустой секрет
  // пропускаем, чтобы сервер мог использовать уже сохранённое значение.
  async function handleClick() {
    // Правка настроек, отмена или другая проверка делают старый ответ неактуальным.
    const request = { pending: true };
    const channel = section.channel;
    setChecks(prev => ({ ...prev, [channel]: request }));
    // Сравниваем сами объекты запросов. У двух последовательных проверок одного
    // канала одинаковый признак pending, но право обновить результат есть только у последней.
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
