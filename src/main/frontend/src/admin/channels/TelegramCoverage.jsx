import React, { useState, useEffect } from 'react';
import { telegramCoverage } from '../../api';

/**
 * @param {Object} props Данные компонента.
 * @param props.all проверять ли всех пользователей
 * @param props.keys ключи пользователей для запроса
 * @returns {React.ReactNode} сведения о доступности чата Telegram для пользователей
 */
export default function TelegramCoverage({ all, keys }) {
  const [message, setMessage] = useState('');
  // Состав получателей может измениться во время запроса. При смене списка
  // отменяем старую проверку, иначе её результат попадёт к другой группе.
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
