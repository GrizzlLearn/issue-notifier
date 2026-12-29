export const BUILT_IN_RECIPIENTS = [
  ['reporter', 'Автор задачи'],
  ['creator', 'Создатель задачи'],
  ['assignee', 'Исполнитель'],
  ['watchers', 'Наблюдатели'],
];

// Сервер трактует пустую строку как выбор наблюдателей для старых правил. Передаём специальное значение,
// когда администратор явно снял все отметки.
export const NO_RECIPIENTS = 'none';

/**
 * @param raw сохранённая строка со значениями через запятую
 * @returns выбранные источники без служебного значения отказа от доставки
 */
export function selectedRecipients(raw) {
  const chosen = (raw || '').split(',').filter(Boolean);
  if (chosen.length === 0) {
    return ['watchers'];
  }
  return chosen.filter(v => v !== NO_RECIPIENTS);
}

/**
 * В старом формате одна настройка ссылки действует для всех адресатов. Используем её для каждого
 * источника до первого индивидуального выбора.
 *
 * @param rule параметры правила рассылки
 * @returns источники получателей, которым предназначены ссылки на портал
 */
export function portalSources(rule) {
  // Учитываем только текущих получателей. Явно заданный пустой список означает,
  // что портальные ссылки отключены даже при старом флаге portal.
  return selectedRecipients(rule.recipients).filter(source =>
    rule.portalRecipients == null ? rule.portal : rule.portalRecipients.includes(source));
}
