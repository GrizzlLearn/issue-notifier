// Подбираем подписи к сохранённым ключам. Если проект или пользователь удалён,
// оставляем ключ на виду, чтобы его можно было убрать из настроек.
// Отмену передаём вызывающему коду, чтобы он не обновлял уже закрытый диалог.
export async function resolveItems(keys, resolveLabel, signal) {
  // Запросы выполняются параллельно, но подписи возвращаются в порядке сохранённых ключей.
  return Promise.all(keys.map(async key => {
    let label;
    try {
      label = await resolveLabel(key, signal);
    } catch (e) {
      if (e.name === 'AbortError') throw e;
      label = null;
    }
    return { value: key, label: label || key };
  }));
}
