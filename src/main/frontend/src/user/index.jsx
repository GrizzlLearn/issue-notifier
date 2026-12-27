import React from 'react';
import ReactDOM from 'react-dom';
import { canOpenSettings } from '../api';
import UserSettingsModal from './UserSettingsModal';

// Обработчик в nav.js загружает этот модуль при первом нажатии на ссылку.
// Здесь создаём контейнер и регистрируем функцию открытия диалога.

// Идемпотентное монтирование — безопасно при двойном вызове скрипта
let root = document.getElementById('issue-notifier-user-root');
if (!root) {
  root = document.createElement('div');
  root.id = 'issue-notifier-user-root';
  document.body.appendChild(root);
}

// Размонтирование освобождает обработчики диалога и отменяет загрузку данных.
// Контейнер остаётся на странице Jira для следующего открытия.
function close() {
  ReactDOM.unmountComponentAtNode(root);
}

// Обёртки-состояния нет намеренно: загрузчик вызывает эту функцию сразу после
// загрузки бандла, а useEffect к тому моменту ещё не отработал бы.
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
