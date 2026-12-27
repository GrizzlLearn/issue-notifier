// При отключении личных уведомлений обязательный канал администратора
// остаётся активным. Его нельзя снять в личных настройках.
export function activeChannels(settings) {
  if (settings.enabled === false) return settings.requiredChannel ? [settings.requiredChannel] : [];
  return settings.channels ?? [];
}

// Защищаем обязательный канал и при прямом вызове из обработчика. Если выбор
// запрещён, возвращаем исходный объект без изменений.
export function toggleDeliveryChannel(settings, id) {
  if (settings.enabled === false || id === settings.requiredChannel) return settings;
  const channels = activeChannels(settings);
  const next = channels.includes(id) ? channels.filter(c => c !== id) : [...channels, id];
  return { ...settings, channels: next };
}
