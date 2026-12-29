// Справочники страницы (проекты, статусы, каталог действий) сервлет кладёт прямо
// в HTML — см. AdminPageData. Поэтому поиск проектов идёт по массиву в памяти
// браузера, без запросов на каждое нажатие клавиши.
export const PAGE_DATA = window.ISSUE_NOTIFIER_DATA || { projects: [], statuses: [], actions: [], userFields: [] };

export const DEFAULT_CONTEXT = 'default';
export const hintStyle = { fontSize: 11, color: '#707070' };

/**
 * Состав для экрана совпадает с ProjectContexts.resolve: явный проект
 * побеждает категорию, остальные проекты принадлежат встроенному контексту.
 *
 * @param context контекст, для которого действуют настройки
 * @param contexts контексты проектов в текущей конфигурации
 * @returns проекты, для которых выбранный контекст имеет приоритет
 */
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

export const PROJECT_LABELS = Object.fromEntries(PAGE_DATA.projects.map(p => [p.value, p.label]));
export const CATEGORY_LABELS = Object.fromEntries((PAGE_DATA.categories || []).map(c => [c.value, c.label]));


/**
 * Упоминания доступны всегда. Для раздельных комментариев действует настройка контекста,
 * для остальных событий — общие переключатели. Рассылки редактируются отдельно.
 *
 * @param values значения полей формы с учётом несохранённых правок
 * @param context контекст, для которого действуют настройки
 * @returns действия, доступные с учётом общих настроек и режима JSM
 */
export function visibleActions(values, context) {
  return (PAGE_DATA.actions || []).filter(action => {
    if (action.jsmComment) return Boolean(context?.separateJsm);
    if (['dailyReminder', 'monthlySummary'].includes(action.key)) return false;
    return action.key === 'mention' || values[`features.${action.key}`] === 'true';
  });
}

/**
 * После смены рабочего процесса в сохранённом правиле могут остаться старые статусы.
 * Учитываем только те, которые сейчас доступны в конкретном проекте.
 *
 * @param key ключ проекта Jira
 * @param map выбранные статусы по ключам проектов
 * @returns выбранные статусы, которые ещё доступны в проекте
 */
export function selectedProjectStatuses(key, map) {
  const available = PAGE_DATA.projectStatuses?.[key] || [];
  return (map[key] || []).filter(id => available.includes(id));
}

/**
 * Исходное действие может быть скрыто общим переключателем. Для наследования текста ищем его в полном
 * каталоге, включая отключённые действия.
 *
 * @param action описание действия и его каналов
 * @returns базовое действие для наследования шаблона JSM или null для обычного действия
 */
export function baseTemplateAction(action) {
  if (!action.jsmComment) return null;
  return PAGE_DATA.actions.find(item => item.key === (action.mention ? 'mention' : 'commentAdded'));
}

/**
 * В старых правилах период проверки отсутствует. Подставляем прежнее значение, чтобы при открытии и
 * сохранении не менять условия отбора.
 *
 * @param hours проверяемое число часов
 * @returns true для целого числа от 1 до 2147483647 включительно
 */
export function validHours(hours = 24) {
  return Number.isInteger(hours) && hours > 0 && hours <= 2147483647;
}

/**
 * @param rule параметры правила рассылки
 * @returns первая ошибка в условиях рассылки или пустая строка
 */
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
