import React from 'react';

/**
 * Статус находится в одной строке с кнопками. Краткое сообщение оставляет место для действий даже в
 * узком диалоге.
 *
 * @param {Object} props Данные компонента.
 * @param props.error сообщение об ошибке
 * @param props.success сообщение об успешном сохранении
 * @returns {React.ReactNode} сообщение о результате сохранения
 */
export default function StatusBanner({ error, success }) {
  // Предыдущее подтверждение ещё может быть видно по таймеру. Ошибку новой
  // попытки показываем сразу, не дожидаясь окончания этого таймера.
  if (error) return <span className="in-status-text is-error">{error}</span>;
  if (success) return <span className="in-status-text is-success">Сохранено</span>;
  return null;
}
