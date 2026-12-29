import { PAGE_DATA } from '../adminData';
import { examples } from '../templates/TemplateHelp';

export const weekdays = ['Понедельник', 'Вторник', 'Среда', 'Четверг', 'Пятница', 'Суббота', 'Воскресенье'];

/**
 * Ноль в поле дня недели или числа месяца снимает это ограничение. Если оба значения нулевые, показываем
 * ежедневное расписание с учётом пропуска выходных.
 *
 * @param rule параметры правила рассылки
 * @returns подпись периодичности запуска правила
 */
export function scheduleLabel(rule) {
  if (rule.weekday) return 'Еженедельно · ' + weekdays[rule.weekday - 1];
  return rule.day ? rule.day + '-го числа каждого месяца' : rule.weekdaysOnly ? 'По будням' : 'Ежедневно';
}

const channels = { MATTERMOST: 'Mattermost', TELEGRAM: 'Telegram', EMAIL: 'Email' };

/**
 * Заполняем даже выключенные каналы, чтобы при их подключении у правила уже
 * был пример текста. Саму рассылку администратор включает отдельно.
 *
 * @param preset исходные параметры нового правила
 * @returns новое правило с начальными параметрами расписания
 */
export function createRule(preset) {
  const action = PAGE_DATA.actions.find(a => a.key === preset);
  // Ежемесячная сводка адресована авторам, ежедневное напоминание — исполнителям.
  // Это начальные значения, которые администратор может изменить до включения правила.
  const monthly = preset === 'monthlySummary';
  const templates = {};
  for (const channel of Object.keys(channels)) {
    const example = action ? examples(action, { channel, templateKey: 'body' })[0][2]
      : 'Здравствуйте, {recipient}!\n\n{list_of_tasks}';
    templates[channel] = example.replace(/\n/g, channel === 'EMAIL' ? '<br>' : '\n');
  }
  return {
    name: action?.title || 'Новая рассылка', enabled: false, day: monthly ? 1 : 0, weekday: 0, time: '10:00',
    recipients: monthly ? 'reporter' : 'assignee', portalRecipients: monthly ? ['reporter'] : [], missingComment: preset === 'dailyReminder',
    commentHours: 24,
    statuses: {}, templates, subject: '',
  };
}
