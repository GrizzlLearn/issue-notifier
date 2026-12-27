import React from 'react';

// В строке кнопок статус компактный: полноразмерный aui-message ломал бы её раскладку.
export default function StatusBanner({ error, success }) {
  // Предыдущее подтверждение ещё может быть видно по таймеру. Ошибку новой
  // попытки показываем сразу, не дожидаясь окончания этого таймера.
  if (error) return <span className="in-status-text is-error">{error}</span>;
  if (success) return <span className="in-status-text is-success">Сохранено</span>;
  return null;
}
