import React from 'react';
import ReactDOM from 'react-dom';
import { canOpenSettings } from '../api';
import UserSettingsModal from './UserSettingsModal';

// Обработчик в nav.js загружает этот модуль при первом нажатии на ссылку.
// Здесь создаём контейнер и регистрируем функцию открытия диалога.

// Скрипт может выполниться повторно на уже открытой странице Jira. Используем существующий контейнер,
// чтобы не создать второй диалог.
let root = document.getElementById('issue-notifier-user-root');
if (!root) {
  root = document.createElement('div');
  root.id = 'issue-notifier-user-root';
  document.body.appendChild(root);
}

/**
 * Размонтирование освобождает обработчики диалога и отменяет загрузку данных.
 * Контейнер остаётся на странице Jira для следующего открытия.
 */
function close() {
  ReactDOM.unmountComponentAtNode(root);
}

// Загрузчик открывает диалог сразу после выполнения модуля. Регистрируем функцию синхронно, поскольку к
// первому вызову эффект React ещё может не выполниться.
window.ISSUE_NOTIFIER_OPEN = async () => {
  // Страница Jira может оставаться открытой после изменения прав. Проверяем
  // доступ при каждом открытии, даже если скрипт уже загружен.
  if (!await canOpenSettings()) {
    close();
    window.alert('Не удалось открыть настройки уведомлений. Проверьте доступ и обновите страницу.');
    return;
  }
  ReactDOM.render(<UserSettingsModal onClose={close} />, root);
};
