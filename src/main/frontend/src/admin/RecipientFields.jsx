import React, { useState } from 'react';
import { PAGE_DATA, hintStyle, selectedProjectStatuses } from './adminData';

// Закрывающие статусы задаются отдельно для каждого выбранного проекта:
// в разных workflow закрытие называется по-разному. Строка проекта — кнопка:
// раскрывается список статусов, выбранные видны чипами и без раскрытия.
export function ProjectStatusesField({ labels, selected, statuses, disabled, map, onChange, digest, portals, setPortal }) {
  const [openProject, setOpenProject] = useState(digest && selected.length === 1 ? selected[0] : null);
  const [search, setSearch] = useState('');
  const query = search.trim().toLowerCase();
  // Общий справочник даёт названия статусов. Допустимые ID берём из рабочих
  // процессов открытого проекта, даже если в контексте несколько проектов.
  const allowed = new Set(PAGE_DATA.projectStatuses?.[openProject] || []);
  const projectStatuses = statuses.filter(s => allowed.has(s.value));
  const visibleStatuses = projectStatuses.filter(s => s.label.toLowerCase().includes(query));
  const count = selected.filter(key => selectedProjectStatuses(key, map).length).length;
  const statusNames = Object.fromEntries(statuses.map(s => [s.value, s.label]));

  function toggleStatus(projectKey, statusId, checked) {
    const current = selectedProjectStatuses(projectKey, map);
    const next = checked ? [...current, statusId] : current.filter(id => id !== statusId);
    onChange({ ...map, [projectKey]: next });
  }

  if (selected.length === 0) {
    return <div style={hintStyle}>В контексте нет проектов — отметьте их на вкладке «Контексты проектов», чтобы выбрать статусы.</div>;
  }

  return (
    <div style={{ marginBottom: 12 }}>
      {digest ? (
        <div style={{ marginBottom: 8 }}>
          <strong>Проекты и статусы</strong>
          <div>{count ? `Проектов с выбранными статусами: ${count}.` : 'Статусы не выбраны. Без них рассылка не отправится.'}
            {' '}{selected.length > 1 && 'Раскройте проект и отметьте нужные статусы.'}</div>
        </div>
      ) : <div className="label">Закрывающие статусы по проектам</div>}

      <div className="in-status-list">
        {selected.map(key => {
          const chosen = selectedProjectStatuses(key, map);
          const open = openProject === key;

          return (
            <React.Fragment key={key}>
              <button
                type="button"
                className="in-status-row"
                aria-expanded={open}
                disabled={disabled}
                onClick={() => { setOpenProject(open ? null : key); setSearch(''); }}
              >
                <span className="in-chevron">▶</span>
                <span className="in-status-name">{labels[key] || key}</span>
                <span className="in-status-summary">
                  {chosen.length > 0
                    ? chosen.map(id => (
                      <span key={id} className="in-chip">{statusNames[id] || id}</span>
                    ))
                    : <span className="in-status-empty">статусы не выбраны — уведомления не отправляются</span>}
                </span>
                <span className="in-status-action">{open ? 'Свернуть' : 'Выбрать статусы'}</span>
              </button>

              {open && (
                <div className="in-status-panel">
                  {portals && (
                    <label style={{ display: 'block', marginBottom: 8 }}>
                      ID портала {key}{' '}
                      <input className="text short-field" inputMode="numeric" disabled={disabled}
                             value={portals[key] || ''} onChange={e => setPortal(key, e.target.value.trim())} />
                    </label>
                  )}
                  {!projectStatuses.length && <div style={hintStyle}>
                    {PAGE_DATA.projectStatuses?.[key] ? 'В процессах проекта нет статусов.' : 'Не удалось загрузить статусы проекта.'}
                  </div>}
                  <button
                    disabled={disabled || !projectStatuses.some(st => st.done)}
                    type="button"
                    className="aui-button aui-button-link"
                    style={{ marginBottom: 8, padding: 0 }}
                    onClick={() => onChange({
                      ...map,
                      // дополняем: статус, отмеченный вручную, терять нельзя
                      [key]: [...new Set([...chosen, ...projectStatuses.filter(st => st.done).map(st => st.value)])],
                    })}
                  >
                    Отметить статусы категории «Готово»
                  </button>
                  {digest && projectStatuses.length > 0 && (
                    <div style={{ marginBottom: 8 }}>
                      <input type="search" className="text" aria-label={'Поиск статуса для ' + key}
                        placeholder="Найти статус" value={search} onChange={e => setSearch(e.target.value)} />
                      {!visibleStatuses.length && <span> Статусы не найдены</span>}
                    </div>
                  )}
                  <div className="in-status-grid">
                    {visibleStatuses.map(s => (
                      <label key={s.value} className="in-check">
                        <input
                          type="checkbox"
                          checked={chosen.includes(s.value)}
                          disabled={disabled}
                          onChange={e => toggleStatus(key, s.value, e.target.checked)}
                        />
                        <span>
                          {s.label}
                          {s.done && <span className="in-badge-done">категория «Готово»</span>}
                        </span>
                      </label>
                    ))}
                  </div>
                </div>
              )}
            </React.Fragment>
          );
        })}
      </div>

      <div style={hintStyle}>
        {digest ? 'Чтобы исключить проект из рассылки, снимите все его статусы.'
          : 'Проект без выбранных статусов уведомлений о закрытии не шлёт.'}
      </div>
    </div>
  );
}

// Значения совпадают с константами IssueRecipients на бэкенде.
const BUILT_IN_RECIPIENTS = [
  ['reporter', 'Автор задачи'],
  ['creator', 'Создатель задачи'],
  ['assignee', 'Исполнитель'],
  ['watchers', 'Наблюдатели'],
];

// Значение «ни одного получателя»: пустая настройка на бэкенде означает
// наблюдателей (так действие работало до появления выбора), поэтому снятые
// галки сохраняются отдельным значением — см. IssueRecipients.NONE.
const NO_RECIPIENTS = 'none';

// Выбранные получатели действия; пустая настройка — наблюдатели, как на бэкенде.
export function selectedRecipients(raw) {
  const chosen = (raw || '').split(',').filter(Boolean);
  if (chosen.length === 0) {
    return ['watchers'];
  }
  return chosen.filter(v => v !== NO_RECIPIENTS);
}

// Для старых правил общий флаг задаёт начальное значение всех выбранных источников.
export function portalSources(rule) {
  return selectedRecipients(rule.recipients).filter(source =>
    rule.portalRecipients == null ? rule.portal : rule.portalRecipients.includes(source));
}

export function RecipientLinks({ rule, patch }) {
  const sources = selectedRecipients(rule.recipients);
  if (!sources.length) return null;
  const portals = portalSources(rule);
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

// Кому уходит уведомление: встроенные поля задачи плюс кастомные user picker-поля.
export function RecipientsField({ raw, disabled, onChange, projects }) {
  // Без ограничения по проектам показываем все поля. Явно переданный пустой
  // список оставляет только глобальные поля.
  const scope = projects && new Set(projects);
  const userFields = (PAGE_DATA.userFields || []).filter(field =>
    !scope || field.global || field.projects?.some(key => scope.has(key)));
  const selected = selectedRecipients(raw);

  function toggle(value, checked) {
    const next = checked ? [...selected, value] : selected.filter(v => v !== value);
    onChange((next.length ? next : [NO_RECIPIENTS]).join(','));
  }

  return (
    <div className="field-group" style={{ marginBottom: 12 }}>
      <div className="label">Кому отправлять</div>

      <div className="in-check-grid">
        {BUILT_IN_RECIPIENTS.map(([value, label]) => (
          <label key={value} className="in-check">
            <input
              type="checkbox"
              checked={selected.includes(value)}
              disabled={disabled}
              onChange={e => toggle(value, e.target.checked)}
            />
            <span>{label}</span>
          </label>
        ))}
      </div>

      <div style={{ marginTop: 8 }}>
        <div style={{ fontWeight: 600, marginBottom: 4 }}>Поля с пользователями</div>
        {userFields.length === 0 && <div style={hintStyle}>Нет доступных полей с пользователями.</div>}
        <div className="in-check-grid">
          {userFields.map(field => (
            <label key={field.value} className="in-check">
              <input
                type="checkbox"
                checked={selected.includes(field.value)}
                disabled={disabled}
                onChange={e => toggle(field.value, e.target.checked)}
              />
              <span>
                {field.label}{' '}
                <span className="in-field-id" title={field.value}>ID {field.value.replace(/^customfield_/, '')}</span>
                <span className="in-check-note"> · {field.scope}</span>
              </span>
            </label>
          ))}
        </div>
      </div>

      <div style={hintStyle}>
        Поле без значения в конкретной задаче получателя не даёт —
        выбирать поля отдельно на каждый тип задачи не нужно.
      </div>
    </div>
  );
}

