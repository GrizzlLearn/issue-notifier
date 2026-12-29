/**
 * Пока подсказки Jira открыты, первое нажатие Escape закрывает их. Диалог должен остаться на экране для
 * продолжения ввода.
 *
 * @param event событие нажатия клавиши в диалоге
 * @param close обработчик закрытия диалога
 */
export function handleDialogEscape(event, close) {
  if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing || event.nativeEvent?.isComposing) return;
  const picker = event.target?.closest?.('.jira-multi-select');
  if (picker && (picker.matches('[aria-expanded="true"]') || picker.querySelector('[aria-expanded="true"]'))) return;

  event.preventDefault();
  event.stopPropagation();
  // Удержание клавиши порождает повторные события. Пропускаем их, чтобы одно нажатие не закрыло и
  // вложенное окно, и родительский диалог.
  if (!event.repeat) close();
}

/**
 * Закрывает диалог, если вложенный элемент не обработал Escape.
 *
 * @param event событие нажатия клавиши в диалоге
 */
export function closeNativeDialog(event) {
  handleDialogEscape(event, () => event.currentTarget.close());
}
