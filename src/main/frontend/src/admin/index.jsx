import React from 'react';
import ReactDOM from 'react-dom';
import AdminApp from './AdminApp';

import { PAGE_DATA } from './adminData';
import { TemplateGuide } from './templates/TemplateHelp';

// Один контейнер обслуживает настройки и справку по шаблонам. Выбираем экран до монтирования, чтобы по
// прямой ссылке на примеры не загружать форму настроек.
const root = document.getElementById('issue-notifier-admin-root');
if (root) {
  // Примеры можно открыть по прямой ссылке. Ищем ключ только среди шаблонов,
  // которые сервер передал для этой страницы. Устаревшая ссылка откроет настройки.
  const key = new URLSearchParams(window.location.search).get('templateHelp');
  const action = key && PAGE_DATA.actions.find(a => a.channels.some(ch => ch.templateKey === key));
  const ch = action && action.channels.find(channel => channel.templateKey === key);
  ReactDOM.render(ch ? <TemplateGuide action={action} ch={ch} /> : <AdminApp />, root);
}
