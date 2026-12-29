import { templateSnapshot } from '../templates/templateCopy';

/**
 * Копируем действующие тексты всех каналов, в том числе отключённых. Унаследованные шаблоны JSM
 * становятся самостоятельными, а состав проектов и включённые действия администратор задаёт заново.
 *
 * @param source исходный контекст с шаблонами
 * @returns новый контекст с копией шаблонов и пустым списком проектов
 */
export function newContext(source) {
  const templates = templateSnapshot(source);
  return { id: `new-${Date.now()}`, name: '', projects: [], categories: [], actions: {}, templates, closedStatuses: {} };
}
