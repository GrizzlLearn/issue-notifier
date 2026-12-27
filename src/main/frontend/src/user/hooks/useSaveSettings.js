import { useState } from 'react';
import { saveUserSettings } from '../../api';
import { useSuccessTimer } from './useSuccessTimer';

// «Настройки» и «Наблюдение» редактируют один объект. Замещение сохраняется отдельно.
export function useSaveSettings(settings, onSaved, saving, setSaving) {
  const [error, setError] = useState(null);
  const [success, showSuccess] = useSuccessTimer();

  // У каждой вкладки свои сообщения об ошибках, но запрос сохраняет обе вкладки.
  // Пока он выполняется, повторное сохранение из соседней вкладки тоже блокируется.
  async function save(problem) {
    if (saving) return;
    if (problem) {
      setError(problem);
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const normalized = { ...settings, telegramChatId: (settings.telegramChatId || '').trim() };
      await saveUserSettings(normalized);
      // В поле остаётся исходный текст. Если записать в снимок обрезанное значение,
      // сразу после сохранения диалог посчитает пробелы новой правкой.
      onSaved(settings);
      showSuccess();
    } catch (e) {
      setError(e.message);
    } finally {
      setSaving(false);
    }
  }

  return { error, success, save };
}
