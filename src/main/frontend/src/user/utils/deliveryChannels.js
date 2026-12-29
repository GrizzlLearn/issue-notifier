/**
 * При отключении личной доставки оставляем только обязательный канал, если он задан. Список
 * дополнительных каналов при этом сохраняется для повторного включения.
 *
 * @param settings настройки, действующие для выбранных каналов
 * @returns доступные каналы доставки с учётом настроек
 */
export function activeChannels(settings) {
  if (settings.enabled === false) return settings.requiredChannel ? [settings.requiredChannel] : [];
  return settings.channels ?? [];
}

/**
 * Защищаем обязательный канал и при прямом вызове из обработчика. Если выбор
 * запрещён, возвращаем исходный объект без изменений.
 *
 * @param settings настройки, действующие для выбранных каналов
 * @param id идентификатор переключаемого канала
 * @returns обновлённые настройки или исходный объект при запрете изменения
 */
export function toggleDeliveryChannel(settings, id) {
  if (settings.enabled === false || id === settings.requiredChannel) return settings;
  const channels = activeChannels(settings);
  const next = channels.includes(id) ? channels.filter(c => c !== id) : [...channels, id];
  return { ...settings, channels: next };
}
