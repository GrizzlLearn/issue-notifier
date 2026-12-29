import React from 'react';
import { PAGE_DATA, hintStyle } from '../adminData';
import { BUILT_IN_RECIPIENTS, selectedRecipients, portalSources } from './recipientUtils';

/**
 * Выбор ссылки зависит от источника получателя. Один человек может попасть в правило сразу по нескольким
 * полям.
 *
 * @param {Object} props Данные компонента.
 * @param props.rule параметры правила рассылки
 * @param props.patch обработчик изменения отдельных полей правила
 * @param props.projects проекты, доступные в текущем контексте
 * @returns {React.ReactNode} настройки ссылок для получателей
 */
export default function RecipientLinks({ rule, patch, projects }) {
  const sources = selectedRecipients(rule.recipients);
  if (!sources.length) return null;
  const selected = new Set(projects);
  const scope = PAGE_DATA.projects.filter(project => selected.has(project.value));
  const jira = scope.filter(project => !project.serviceDesk).map(project => project.value);
  const jsm = scope.filter(project => project.serviceDesk).map(project => project.value);
  if (!scope.length) return null;
  const portals = portalSources(rule);
  // У разных пользовательских полей могут совпадать названия. Номер помогает
  // выбрать нужное поле при настройке портальной ссылки.
  const names = new Map(BUILT_IN_RECIPIENTS);
  for (const field of PAGE_DATA.userFields || []) {
    names.set(field.value, field.label + ' · ID ' + field.value.replace(/^customfield_/, ''));
  }
  // Сохраняем тип ссылки для поля или роли. Конкретные пользователи станут
  // известны только при обработке задач на сервере.
  /**
   * @param source источник получателей
   * @param portal использовать ли для них ссылку на портал
   */
  function change(source, portal) {
    patch({ portalRecipients: sources.filter(key => key === source ? portal : portals.includes(key)) });
  }
  return (
    <div className="field-group" style={{ marginBottom: 12 }}>
      <div className="label">Ссылки для получателей</div>
      {jira.length > 0 && <p><strong>Обычные проекты ({jira.join(', ')})</strong> — всегда «Задача в Jira».</p>}
      {jsm.length > 0 && <p><strong>Проекты JSM ({jsm.join(', ')})</strong> — выберите тип ссылки для каждого источника получателей.</p>}
      {jsm.length > 0 && sources.map(source => (
        <label key={source} style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 6 }}>
          <span style={{ width: 240 }}>{names.get(source) || source}</span>
          <select className="select" value={portals.includes(source) ? 'portal' : 'jira'}
            onChange={e => change(source, e.target.value === 'portal')}>
            <option value="jira">Задача в Jira</option>
            <option value="portal">Заявка на портале JSM</option>
          </select>
        </label>
      ))}
      {jsm.length > 0 && portals.length > 0 && (
        <div style={hintStyle}>Портал определяется автоматически для каждого проекта JSM. Если он недоступен получателю, используется ссылка на задачу в Jira.</div>
      )}
      {jsm.length > 0 && portals.length > 0 && portals.length < sources.length && (
        <div style={hintStyle}>Если получатель указан в нескольких полях, задача попадёт в список один раз со ссылкой на портал.</div>
      )}
    </div>
  );
}
