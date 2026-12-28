import { templateSnapshot } from '../templates/templateCopy';

/** Снимок текстов всех каналов, включая отключённые. Наследуемые тексты JSM
 * становятся собственными, чтобы не переносить настройки действий источника. */
export function newContext(source) {
  const templates = templateSnapshot(source);
  return { id: `new-${Date.now()}`, name: '', projects: [], categories: [], actions: {}, templates, closedStatuses: {} };
}
