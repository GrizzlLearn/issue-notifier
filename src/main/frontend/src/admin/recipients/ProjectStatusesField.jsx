import React, { useState } from 'react';
import { PAGE_DATA, hintStyle, selectedProjectStatuses } from '../adminData';

/**
 * Закрывающие статусы задаются отдельно для каждого выбранного проекта:
 * в разных workflow закрытие называется по-разному. Строка проекта — кнопка:
 * раскрывается список статусов, выбранные видны чипами и без раскрытия.
 *
 * @param {Object} props Данные компонента.
 * @param props.labels подписи элементов по ключам
 * @param props.selected выбранные элементы
 * @param props.statuses доступные статусы задач по проектам
 * @param props.disabled запрещено ли редактирование
 * @param props.map выбранные статусы по ключам проектов
 * @param props.onChange обработчик изменения значения
 * @param props.digest используется ли поле в настройках рассылки
 * @returns {React.ReactNode} поля выбора статусов для каждого проекта
 */
export default function ProjectStatusesField({ labels, selected, statuses, disabled, map, onChange, digest }) {
  const [openProject, setOpenProject] = useState(digest && selected.length === 1 ? selected[0] : null);
  const [search, setSearch] = useState('');
  const query = search.trim().toLowerCase();
  // Общий справочник даёт названия статусов. Допустимые ID берём из рабочих
  // процессов открытого проекта, даже если в контексте несколько проектов.
  // Общий справочник содержит статусы всех проектов. Сначала ограничиваем его
  // рабочим процессом открытого проекта и только затем ищем по названию.
  const allowed = new Set(PAGE_DATA.projectStatuses?.[openProject] || []);
  const projectStatuses = statuses.filter(s => allowed.has(s.value));
  const visibleStatuses = projectStatuses.filter(s => s.label.toLowerCase().includes(query));
  const count = selected.filter(key => selectedProjectStatuses(key, map).length).length;
  const statusNames = Object.fromEntries(statuses.map(s => [s.value, s.label]));

  // Одинаковый статус может встречаться в нескольких проектах. Обновляем только список того проекта,
  // который сейчас редактирует администратор.
  /**
   * @param projectKey ключ проекта
   * @param statusId идентификатор статуса
   * @param checked включить ли статус в выборку
   */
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
                      // Дополняем список уже выбранных статусов. Замена всего списка потеряла бы
                      // значения, которые администратор отметил вручную.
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
