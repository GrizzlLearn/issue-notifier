import React from 'react';
import { PAGE_DATA, hintStyle } from '../adminData';
import { BUILT_IN_RECIPIENTS, selectedRecipients, portalSources } from './recipientUtils';

/** Задаёт тип ссылки для каждого источника получателей рассылки. */
export default function RecipientLinks({ rule, patch }) {
  const sources = selectedRecipients(rule.recipients);
  if (!sources.length) return null;
  const portals = portalSources(rule);
  // У разных пользовательских полей могут совпадать названия. Номер помогает
  // выбрать нужное поле при настройке портальной ссылки.
  const names = new Map(BUILT_IN_RECIPIENTS);
  for (const field of PAGE_DATA.userFields || []) {
    names.set(field.value, field.label + ' · ID ' + field.value.replace(/^customfield_/, ''));
  }
  // Сохраняем тип ссылки для поля или роли. Конкретные пользователи станут
  // известны только при обработке задач на сервере.
  function change(source, portal) {
    patch({ portalRecipients: sources.filter(key => key === source ? portal : portals.includes(key)) });
  }
  return (
    <div className="field-group" style={{ marginBottom: 12 }}>
      <div className="label">Ссылки для получателей</div>
      {sources.map(source => (
        <label key={source} style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 6 }}>
          <span style={{ width: 240 }}>{names.get(source) || source}</span>
          <select className="select" value={portals.includes(source) ? 'portal' : 'jira'}
            onChange={e => change(source, e.target.value === 'portal')}>
            <option value="jira">Задача в Jira</option>
            <option value="portal">Заявка на портале JSM</option>
          </select>
        </label>
      ))}
      {portals.length > 0 && portals.length < sources.length && (
        <div style={hintStyle}>Если получатель указан в нескольких полях, задача попадёт в список один раз со ссылкой на портал.</div>
      )}
    </div>
  );
}
