import { PAGE_DATA, baseTemplateAction } from '../adminData';

export const templateActions = PAGE_DATA.actions.filter(a => !['dailyReminder', 'monthlySummary'].includes(a.key));

/**
 * Копируем тексты, которые фактически использует правило, включая унаследованные. Учитываем отключённые
 * каналы, поскольку их можно включить позже.
 *
 * @param source исходный контекст с шаблонами
 * @returns копия шаблонов для нового контекста
 */
export function templateSnapshot(source) {
  const templates = {};
  if (source) {
    for (const action of templateActions) {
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
  return templates;
}

const fields = { subjectKey: 'Тема письма', templateKey: 'Сообщение', templateKeyNoText: 'Без текста комментария' };

/**
 * @param source исходный контекст с шаблонами
 * @param target контекст, в который копируются шаблоны
 * @param actions действия, доступные для настройки
 * @param channels каналы, участвующие в операции
 * @param overwrite разрешена ли замена заполненных полей
 * @returns список изменений с исходными и предлагаемыми значениями
 */
export function copyPlan(source, target, actions, channels, overwrite) {
  const plan = { rows: [], empty: 0, same: 0, protected: 0, inherited: 0 };
  if (!source || !target || source.id === target.id) return plan;
  const texts = templateSnapshot(source);
  const parent = action => target.actions?.[action.key]?.inheritTemplates && baseTemplateAction(action);
  for (const action of actions) {
    const linked = templateActions.filter(item => parent(item)?.key === action.key).map(item => item.title);
    for (const ch of action.channels) {
      if (!channels.includes(ch.channel)) continue;
      for (const [field, label] of Object.entries(fields)) {
        const key = ch[field];
        if (!key) continue;
        const before = target.templates?.[key] || '';
        const after = texts[key] || '';
        // При наследовании собственный текст временно скрыт. Оставляем его и исходный шаблон без
        // изменений, чтобы копирование не затронуло другие действия.
        if (parent(action)) plan.inherited++;
        else if (!after.trim()) plan.empty++;
        else if (before === after) plan.same++;
        else if (before.trim() && !overwrite) plan.protected++;
        else plan.rows.push({ key, before, after, linked, title: action.title, channel: ch.channel, label });
      }
    }
  }
  return plan;
}

/**
 * @param contexts контексты проектов в текущей конфигурации
 * @param target контекст, в который копируются шаблоны
 * @param rows выбранные строки плана копирования
 * @returns контексты после копирования только выбранных полей
 */
export function applyCopy(contexts, target, rows) {
  if (!rows.length) return contexts;
  const patch = Object.fromEntries(rows.map(row => [row.key, row.after]));
  return contexts.map(c => c.id === target.id ? { ...c, templates: { ...c.templates, ...patch } } : c);
}

/**
 * Сравниваем слова, теги и параметры как отдельные элементы. Ограничиваем размер матрицы, чтобы большие
 * письма не заняли всю память страницы.
 *
 * @param before исходный текст шаблона
 * @param after предлагаемый текст шаблона
 * @returns две последовательности фрагментов с отмеченными отличиями
 */
export function compareText(before, after) {
  const tokens = text => text.match(/<[^<>]+>|\{[^{}]+\}|[\p{L}\p{N}_]+|\s+|./gu) || [];
  const a = tokens(before);
  const b = tokens(after);
  if (!a.length || !b.length || a.length > 3000 || a.length * b.length > 100000) {
    return [[{ text: before, changed: true }], [{ text: after, changed: true }]];
  }
  const lengths = Array.from({ length: a.length + 1 }, () => new Uint32Array(b.length + 1));
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      lengths[i][j] = a[i] === b[j] ? lengths[i + 1][j + 1] + 1
        : Math.max(lengths[i + 1][j], lengths[i][j + 1]);
    }
  }
  const left = [], right = [];
  let i = 0, j = 0;
  while (i < a.length || j < b.length) {
    if (a[i] === b[j]) {
      left.push({ text: a[i++] });
      right.push({ text: b[j++] });
    } else if (j === b.length || (i < a.length && lengths[i + 1][j] >= lengths[i][j + 1])) {
      left.push({ text: a[i++], changed: true });
    } else {
      right.push({ text: b[j++], changed: true });
    }
  }
  return [left, right];
}
