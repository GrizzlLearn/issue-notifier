/**
 * @param context контекст, для которого действуют настройки
 * @param actionKey ключ действия в контексте
 * @returns параметры действия или выключенное действие без получателей
 */
export function contextAction(context, actionKey) {
  // Для отсутствующей записи создаём отдельный объект. Простое открытие карточки
  // не должно добавлять действие в черновик контекста.
  return (context.actions || {})[actionKey] || { enabled: false, recipients: '' };
}
