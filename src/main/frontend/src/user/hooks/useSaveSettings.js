import { useState } from 'react';
import { saveUserSettings } from '../../api';
import { useSuccessTimer } from './useSuccessTimer';

/**
 * @param settings личные настройки пользователя в форме
 * @param onSaved обработчик успешного сохранения
 * @param saving выполняется ли сохранение формы
 * @param setSaving обработчик изменения признака сохранения
 * @returns состояние ошибки, признак успеха и функция сохранения
 */
export function useSaveSettings(settings, onSaved, saving, setSaving) {
  const [error, setError] = useState(null);
  const [success, showSuccess] = useSuccessTimer();

  // У каждой вкладки свои сообщения об ошибках, но запрос сохраняет обе вкладки.
  // Пока он выполняется, повторное сохранение из соседней вкладки тоже блокируется.
  /**
   * @param problem ошибка проверки формы или пустая строка
   * @returns {Promise<void>} завершается после проверки и сохранения формы
   */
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
      // Сравниваем снимок с тем, что пользователь видит в поле. Если удалить пробелы только в снимке,
      // сразу после сохранения форма снова покажет несохранённые изменения.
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
