/**
 * Подбираем подписи к сохранённым ключам. Если проект или пользователь удалён,
 * оставляем ключ на виду, чтобы его можно было убрать из настроек.
 * Отмену передаём вызывающему коду, чтобы он не обновлял уже закрытый диалог.
 *
 * @param keys ключи в порядке отображения выбранных элементов
 * @param resolveLabel функция загрузки подписи по ключу
 * @param signal сигнал отмены запроса при смене данных или закрытии формы
 * @returns {Promise} элементы с подписями в порядке исходных ключей
 */
export async function resolveItems(keys, resolveLabel, signal) {
  // Загружаем подписи параллельно. Собираем их в порядке сохранённых ключей, чтобы скорость ответа не
  // меняла порядок выбранных элементов.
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
