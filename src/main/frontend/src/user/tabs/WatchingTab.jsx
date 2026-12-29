import React, { useState } from 'react';
import { apiBase } from '../../api';
import AjsMultiSelect from '../../shared/AjsMultiSelect';
import StatusBanner from '../components/StatusBanner';
import { useSaveSettings } from '../hooks/useSaveSettings';

/**
 * Вкладка «Наблюдение»: в каких проектах получать уведомления об изменениях задач,
 * за которыми пользователь наблюдает. Появляется только когда администратор включил
 * эту рассылку — иначе ограничивать нечего.
 *
 * @param {Object} props Данные компонента.
 * @param props.settings личные настройки пользователя в форме
 * @param props.onChange обработчик изменения значения
 * @param props.projectItems выбранные проекты с подписями
 * @param props.onSaved обработчик успешного сохранения
 * @param props.saving выполняется ли сохранение формы
 * @param props.setSaving обработчик изменения признака сохранения
 * @returns {React.ReactNode} вкладка наблюдения за изменениями задач
 */
export default function WatchingTab({ settings, onChange, projectItems, onSaved, saving, setSaving }) {
  const { error, success, save } = useSaveSettings(settings, onSaved, saving, setSaving);

  const projects = settings.projects ?? ['*'];
  const allProjects = projects.length === 1 && projects[0] === '*';

  // При выборе «Все проекты» в черновике остаётся только специальный ключ «*».
  // Запоминаем конкретные проекты отдельно, чтобы вернуть выбор при снятии отметки.
  const [explicitProjects, setExplicitProjects] = useState(allProjects ? [] : projects);

  /**
   * @param keys ключи проектов после изменения выбора
   */
  function handleProjectsChange(keys) {
    setExplicitProjects(keys);
    onChange({ ...settings, projects: keys });
  }

  /**
   * @param checked включить ли наблюдение за всеми проектами
   */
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
        {/*
         * При выборе всех проектов скрываем поле без удаления из DOM. Виджет сохраняет названия проектов
         * для возврата к прежнему списку.
         */}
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
