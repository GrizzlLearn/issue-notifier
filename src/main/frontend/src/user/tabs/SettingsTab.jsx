import React from 'react';
import StatusBanner from '../components/StatusBanner';
import CommentTextChoice from '../components/CommentTextChoice';
import { useSaveSettings } from '../hooks/useSaveSettings';
import { activeChannels, toggleDeliveryChannel } from '../utils/deliveryChannels';

const CHANNELS = [
  { id: 'EMAIL', label: 'Email' },
  { id: 'MATTERMOST', label: 'Mattermost' },
  { id: 'TELEGRAM', label: 'Telegram' },
];

/**
 * @param {Object} props Данные компонента.
 * @param props.settings личные настройки пользователя в форме
 * @param props.onChange обработчик изменения значения
 * @param props.telegramBotUsername имя бота для ссылки на чат Telegram
 * @param props.onSaved обработчик успешного сохранения
 * @param props.saving выполняется ли сохранение формы
 * @param props.setSaving обработчик изменения признака сохранения
 * @returns {React.ReactNode} вкладка личных настроек доставки
 */
export default function SettingsTab({ settings, onChange, telegramBotUsername, onSaved, saving, setSaving }) {
  const { error, success, save } = useSaveSettings(settings, onSaved, saving, setSaving);

  const channels = activeChannels(settings);

  // Администратор определяет доступные каналы, пользователь выбирает среди них.
  // Если список доступных каналов отсутствует, показываем весь каталог.
  const enabledChannels = settings.enabledChannels ?? CHANNELS.map(ch => ch.id);
  const visibleChannels = CHANNELS.filter(ch => enabledChannels.includes(ch.id));

  const chatId = (settings.telegramChatId || '').trim();
  const chatIdInvalid = channels.includes('TELEGRAM') && chatId !== '' && !/^-?\d+$/.test(chatId);
  // Проверяем сочетание доступных каналов и личного выбора. Предупреждаем до сохранения, если при таких
  // настройках пользователь ничего не получит.
  const required = ch => ch.id === settings.requiredChannel;
  const noChannels = !visibleChannels.some(ch => required(ch) || channels.includes(ch.id));
  const telegramWithoutChatId = channels.includes('TELEGRAM') && enabledChannels.includes('TELEGRAM') && chatId === '';

  /**
   * @param id ключ переключаемого канала
   */
  function toggleChannel(id) {
    onChange(toggleDeliveryChannel(settings, id));
  }

  // Для Telegram различаем пустой идентификатор и ошибку формата, чтобы подсказать,
  // где взять номер или что исправить в уже введённом значении.
  const handleSave = () => save(chatIdInvalid
    ? 'Telegram Chat ID — это число, его присылает бот в ответ на /start.'
    : telegramWithoutChatId
      ? 'Для получения уведомлений в Telegram укажите Chat ID.' : null);

  return (
    <div>
      {noChannels && (
        <div className="aui-message aui-message-warning" style={{ marginBottom: 12 }}>
          Не выбран ни один канал доставки — уведомления приходить не будут.
        </div>
      )}
      {telegramWithoutChatId && (
        <div className="aui-message aui-message-warning" style={{ marginBottom: 12 }}>
          Telegram выбран, но Chat ID не указан — в Telegram ничего не придёт.
        </div>
      )}

      <div className="field-group">
        <label className="label">Каналы доставки</label>
        {visibleChannels.length === 0 && (
          <div className="description">Все каналы отключены администратором.</div>
        )}
        {visibleChannels.length > 1 && (
          <label className="in-check" style={{ marginBottom: 8 }}>
            <input
              type="checkbox"
              checked={settings.enabled !== false}
              onChange={event => onChange({ ...settings, enabled: event.target.checked })}
            />
            <span>Включить дополнительные каналы</span>
          </label>
        )}
        {visibleChannels.map(ch => (
          <label key={ch.id} className="in-check" style={{ marginBottom: 4 }}>
            <input
              type="checkbox"
              checked={required(ch) || channels.includes(ch.id)}
              disabled={required(ch) || settings.enabled === false}
              onChange={() => toggleChannel(ch.id)}
            />
            <span>{ch.label}{required(ch) && ' (обязательный канал)'}</span>
          </label>
        ))}
      </div>

      {/*
       * Вариант сообщения выбирает пользователь только в режиме CommentTextMode.USER. В остальных
       * режимах текстом управляет администратор.
       */}
      {(settings.commentTextMode || 'user') === 'user' && (
        <CommentTextChoice
          hidden={Boolean(settings.commentTextHidden)}
          onChange={commentTextHidden => onChange({ ...settings, commentTextHidden })}
        />
      )}

      {channels.includes('TELEGRAM') && (
        <div className="field-group">
          <label className="label" htmlFor="in-telegram-chat-id">Telegram Chat ID</label>
          <input
            id="in-telegram-chat-id"
            className="text"
            type="text"
            inputMode="numeric"
            value={settings.telegramChatId || ''}
            onChange={e => onChange({ ...settings, telegramChatId: e.target.value })}
            placeholder="123456789"
            aria-invalid={chatIdInvalid || telegramWithoutChatId}
            style={{ width: '100%' }}
          />
          {chatIdInvalid && (
            <div className="description" style={{ color: '#ae2a19' }}>
              Chat ID состоит только из цифр (может начинаться с минуса).
            </div>
          )}
          <div className="description">
            {telegramBotUsername
              ? <>Найдите бота <code>@{telegramBotUsername.replace(/^@/, '')}</code> в Telegram и напишите{' '}
                  <code>/start</code> — он ответит вашим числовым ID.</>
              : 'Найдите бота плагина в Telegram, напишите /start — он ответит вашим числовым ID. Имя бота уточните у администратора.'}
          </div>
        </div>
      )}

      {}
      <div className="in-actions">
        <StatusBanner error={error} success={success} />
        <button type="button" className="aui-button aui-button-primary in-actions-end" onClick={handleSave} disabled={saving}>
          {saving ? 'Сохранение…' : 'Сохранить'}
        </button>
      </div>
    </div>
  );
}
