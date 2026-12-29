// Справочники страницы (проекты, статусы, каталог действий) сервлет кладёт прямо
// в HTML — см. AdminPageData. Поэтому поиск проектов идёт по массиву в памяти
// браузера, без запросов на каждое нажатие клавиши.
export const PAGE_DATA = window.ISSUE_NOTIFIER_DATA || { projects: [], statuses: [], actions: [], userFields: [] };

export const DEFAULT_CONTEXT = 'default';
export const hintStyle = { fontSize: 11, color: '#707070' };

// Состав для экрана совпадает с ProjectContexts.resolve: явный проект
// побеждает категорию, остальные проекты принадлежат встроенному контексту.
export function contextProjects(context, contexts) {
  return PAGE_DATA.projects.filter(project => {
    const explicit = contexts.find(c => c.id !== DEFAULT_CONTEXT
      && (c.projects || []).includes(project.value));
    const category = contexts.find(c => c.id !== DEFAULT_CONTEXT
      && project.category && (c.categories || []).includes(project.category));
    return (explicit || category)?.id === context.id
      || (!explicit && !category && context.id === DEFAULT_CONTEXT);
  }).map(project => project.value);
}

// Справочники уже в PAGE_DATA, загружать на вкладках нечего.
export const PROJECT_LABELS = Object.fromEntries(PAGE_DATA.projects.map(p => [p.value, p.label]));
export const CATEGORY_LABELS = Object.fromEntries((PAGE_DATA.categories || []).map(c => [c.value, c.label]));


// Упоминания доступны всегда. Для раздельных комментариев действует настройка контекста,
// для остальных событий — общие переключатели. Рассылки редактируются отдельно.
export function visibleActions(values, context) {
  return (PAGE_DATA.actions || []).filter(action => {
    if (action.jsmComment) return Boolean(context?.separateJsm);
    if (['dailyReminder', 'monthlySummary'].includes(action.key)) return false;
    return action.key === 'mention' || values[`features.${action.key}`] === 'true';
  });
}

// После смены рабочего процесса в сохранённом правиле могут остаться старые статусы.
// Учитываем только те, которые сейчас доступны в конкретном проекте.
export function selectedProjectStatuses(key, map) {
  const available = PAGE_DATA.projectStatuses?.[key] || [];
  return (map[key] || []).filter(id => available.includes(id));
}

// Базовое действие может быть выключено и отсутствовать в visibleActions.
export function baseTemplateAction(action) {
  if (!action.jsmComment) return null;
  return PAGE_DATA.actions.find(item => item.key === (action.mention ? 'mention' : 'commentAdded'));
}

// Старые правила без поля периода используют прежнее окно проверки.
export function validHours(hours = 24) {
  return Number.isInteger(hours) && hours > 0 && hours <= 2147483647;
}

export function conditionError(rule) {
  if (!validHours(rule.dueDays)) return 'Укажите положительное целое число дней.';
  if (!rule.matchAny && ((rule.noDueDate && (rule.overdue || rule.dueToday || rule.dueSoon))
    || (rule.overdue && (rule.dueToday || rule.dueSoon)))) {
    return 'Для несовместимых условий срока исполнения выберите ИЛИ.';
  }
  if (![rule.commentHours, rule.inactiveHours, rule.statusHours].every(hours => validHours(hours))) {
    return 'Укажите положительное целое число часов.';
  }
  if (!rule.matchAny && rule.unassigned && rule.missingComment) {
    return 'Условия «Без исполнителя» и «Без комментария исполнителя» несовместимы. Выберите ИЛИ или снимите одно условие.';
  }
  return '';
}
