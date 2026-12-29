export const LIMIT = 'digest.channelLimit';
export const MAP = 'digest.channelMap';

/**
 * Лимит действует на одну рассылку. Считаем разные названия каналов среди проектов с выбранными
 * статусами и берём максимум по правилам. Сумма завысила бы лимит для независимых запусков.
 *
 * @param contexts контексты проектов в текущей конфигурации
 * @param map привязки каналов Mattermost к проектам
 * @returns максимальное число разных каналов в одном правиле
 */
export function requiredLimit(contexts, map) {
  let maximum = 0;
  for (const context of contexts) {
    for (const rule of context.digests || []) {
      if (!rule.channelsEnabled) continue;
      const names = new Set();
      for (const [key, ids] of Object.entries(rule.statuses || {})) {
        if (!ids?.length) continue;
        const targets = rule.manualChannels ? rule.channelNames : map[key];
        for (const name of targets || []) if (name.trim()) names.add(name.trim());
      }
      maximum = Math.max(maximum, names.size);
    }
  }
  return maximum;
}
