/** Открытые подсказки Jira получают первое нажатие Escape. */
export function handleDialogEscape(event, close) {
  if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing || event.nativeEvent?.isComposing) return;
  const picker = event.target?.closest?.('.jira-multi-select');
  if (picker && (picker.matches('[aria-expanded="true"]') || picker.querySelector('[aria-expanded="true"]'))) return;

  event.preventDefault();
  event.stopPropagation();
  // Удержание клавиши не должно закрыть следующее окно или повторить подтверждение.
  if (!event.repeat) close();
}

export function closeNativeDialog(event) {
  handleDialogEscape(event, () => event.currentTarget.close());
}
