import { PAGE_DATA, baseTemplateAction } from '../adminData';

/** Снимок текстов всех каналов, включая отключённые. Наследуемые тексты JSM
 * становятся собственными, чтобы не переносить настройки действий источника. */
export function newContext(source) {
  const templates = {};
  if (source) {
    for (const action of PAGE_DATA.actions) {
      if (['dailyReminder', 'monthlySummary'].includes(action.key)) continue;
      const base = source.actions?.[action.key]?.inheritTemplates && baseTemplateAction(action);
      for (const target of action.channels) {
        const from = base ? base.channels.find(item => item.channel === target.channel) : target;
        for (const field of ['templateKey', 'templateKeyNoText', 'subjectKey']) {
          if (!target[field] || !from?.[field]) continue;
          const text = source.templates?.[from[field]];
          if (text != null) templates[target[field]] = text;
        }
      }
    }
  }
  return { id: `new-${Date.now()}`, name: '', projects: [], categories: [], actions: {}, templates, closedStatuses: {} };
}
