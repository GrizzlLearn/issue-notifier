// Настройка действия в контексте; записи нет — действие выключено, как на бэкенде.
export function contextAction(context, actionKey) {
  // Для отсутствующей записи создаём отдельный объект. Простое открытие карточки
  // не должно добавлять действие в черновик контекста.
  return (context.actions || {})[actionKey] || { enabled: false, recipients: '' };
}
