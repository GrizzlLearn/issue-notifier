import React, { useState } from 'react';
import { apiBase } from '../../api';
import AjsMultiSelect from '../../shared/AjsMultiSelect';
import StatusBanner from '../components/StatusBanner';
import { useSaveSettings } from '../hooks/useSaveSettings';

// Вкладка «Наблюдение»: в каких проектах получать уведомления об изменениях задач,
// за которыми пользователь наблюдает. Появляется только когда администратор включил
// эту рассылку — иначе ограничивать нечего.
export default function WatchingTab({ settings, onChange, projectItems, onSaved, saving, setSaving }) {
  const { error, success, save } = useSaveSettings(settings, onSaved, saving, setSaving);

  const projects = settings.projects ?? ['*'];
  const allProjects = projects.length === 1 && projects[0] === '*';

  // При выборе «Все проекты» в черновике остаётся только специальный ключ «*».
  // Запоминаем конкретные проекты отдельно, чтобы вернуть выбор при снятии отметки.
  const [explicitProjects, setExplicitProjects] = useState(allProjects ? [] : projects);

  // Обновляем одновременно текущий фильтр и список, который восстановится после отключения «Все проекты».
  function handleProjectsChange(keys) {
    setExplicitProjects(keys);
    onChange({ ...settings, projects: keys });
  }

  // В запрос передаём либо один специальный ключ, либо конкретные проекты. Смешивать эти варианты нельзя.
  function toggleAllProjects(checked) {
    onChange({ ...settings, projects: checked ? ['*'] : explicitProjects });
  }

  // Пустой список нельзя сохранять. При чтении из базы он означал бы «Все проекты»,
  // хотя пользователь только что снял эту отметку.
  const nothingChosen = !allProjects && projects.length === 0;

  return (
    <div>
      <div className="field-group">
        <label className="label" htmlFor="in-projects">Проекты — уведомления об изменениях задач</label>
        <div className="description" style={{ marginBottom: 6 }}>
          Ограничивает только уведомления об изменениях в задачах, за которыми вы наблюдаете:
          правки описания, полей, срока. Упоминания через @ и остальные уведомления
          приходят независимо от этого списка.
        </div>
        <label className="in-check" style={{ marginBottom: 6 }}>
          <input
            type="checkbox"
            checked={allProjects}
            onChange={e => toggleAllProjects(e.target.checked)}
          />
          <span>Все проекты</span>
        </label>
        {/* смонтирован всегда (даже под "Все проекты" скрыт через CSS) — чтобы не терять
            уже введённый набор проектов при переключении чекбокса туда-обратно */}
        <div style={{ display: allProjects ? 'none' : 'block' }}>
          <AjsMultiSelect id="in-projects" initialItems={projectItems} url={`${apiBase()}/projects`}
                          ariaLabel="Проекты" onChange={handleProjectsChange} />
        </div>
        {nothingChosen && (
          <div className="aui-message aui-message-warning" style={{ marginTop: 8 }}>
            Выберите проекты или отметьте «Все проекты» — иначе настройку не сохранить.
          </div>
        )}
      </div>

      <div className="in-actions">
        <StatusBanner error={error} success={success} />
        <button type="button" className="aui-button aui-button-primary in-actions-end"
                onClick={() => save(nothingChosen
                  ? 'Выберите хотя бы один проект или отметьте «Все проекты».'
                  : null)}
                disabled={saving}>
          {saving ? 'Сохранение…' : 'Сохранить'}
        </button>
      </div>
    </div>
  );
}
