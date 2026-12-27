// Значения совпадают с константами IssueRecipients на бэкенде.
export const BUILT_IN_RECIPIENTS = [
  ['reporter', 'Автор задачи'],
  ['creator', 'Создатель задачи'],
  ['assignee', 'Исполнитель'],
  ['watchers', 'Наблюдатели'],
];

// Значение «ни одного получателя»: пустая настройка на бэкенде означает
// наблюдателей (так действие работало до появления выбора), поэтому снятые
// галки сохраняются отдельным значением — см. IssueRecipients.NONE.
export const NO_RECIPIENTS = 'none';

// Выбранные получатели действия; пустая настройка — наблюдатели, как на бэкенде.
export function selectedRecipients(raw) {
  const chosen = (raw || '').split(',').filter(Boolean);
  if (chosen.length === 0) {
    return ['watchers'];
  }
  return chosen.filter(v => v !== NO_RECIPIENTS);
}

// Для старых правил общий флаг задаёт начальное значение всех выбранных источников.
export function portalSources(rule) {
  // Учитываем только текущих получателей. Явно заданный пустой список означает,
  // что портальные ссылки отключены даже при старом флаге portal.
  return selectedRecipients(rule.recipients).filter(source =>
    rule.portalRecipients == null ? rule.portal : rule.portalRecipients.includes(source));
}
