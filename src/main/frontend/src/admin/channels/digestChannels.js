export const LIMIT = 'digest.channelLimit';
export const MAP = 'digest.channelMap';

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
