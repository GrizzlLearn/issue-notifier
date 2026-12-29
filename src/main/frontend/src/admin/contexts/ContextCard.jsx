import React from 'react';
import { PAGE_DATA, DEFAULT_CONTEXT, CATEGORY_LABELS, hintStyle, contextProjects } from '../adminData';
import ItemPicker from './ItemPicker';

/**
 * В обычном контексте администратор выбирает проекты и категории. Состав «Остальных проектов» зависит от
 * всех других карточек, поэтому здесь его нельзя менять вручную.
 *
 * @param {Object} props Данные компонента.
 * @param props.context контекст, для которого действуют настройки
 * @param props.contexts контексты проектов в текущей конфигурации
 * @param props.projects проекты, доступные в текущем контексте
 * @param props.labels подписи элементов по ключам
 * @param props.onChange обработчик изменения значения
 * @param props.onRemove обработчик удаления выбранного элемента
 * @returns {React.ReactNode} карточка контекста с выбором проектов и категорий
 */
export default function ContextCard({ context, contexts, projects, labels, onChange, onRemove }) {
  const categories = PAGE_DATA.categories || [];
  const chosenCategories = context.categories || [];
  const selected = context.projects || [];

  // Выбор категории включает её проекты, кроме тех, которые явно отнесены к другому контексту.
  // Показываем источник выбора, чтобы было понятно, какое правило нужно изменить.
  const effective = new Set(contextProjects(context, contexts));
  const overrides = projects.filter(p => p.category && chosenCategories.includes(p.category) && !effective.has(p.value));
  const viaCategory = new Set(projects
    .filter(p => effective.has(p.value) && !selected.includes(p.value) && p.category && chosenCategories.includes(p.category))
    .map(p => p.value));

  const sdProjects = projects.filter(p => p.serviceDesk);
  const sdKeys = sdProjects.map(p => p.value);
  // Проекты обслуживания выбираются отдельно. Исключаем их из второго списка,
  // чтобы один проект не отображался сразу в двух полях.
  const otherSelected = selected.filter(key => !sdKeys.includes(key));
  const otherViaCategory = [...viaCategory].filter(key => !sdKeys.includes(key) && !selected.includes(key));

  const setSelected = next => onChange({ ...context, projects: next });

  const setCategories = next => onChange({ ...context, categories: next });

  if (context.id === DEFAULT_CONTEXT) {
    return (
      <fieldset className="in-section">
        <legend>Остальные проекты</legend>
        <div style={hintStyle}>
          Встроенный контекст: сюда попадают задачи проектов, которых нет ни в одном
          контексте выше. Удалить его нельзя. Какие действия в нём включены — смотри на вкладке «Действия».
        </div>
      </fieldset>
    );
  }

  return (
    <fieldset className="in-section">
      <legend>{context.name || 'Новый контекст'}</legend>

      <div className="field-group" style={{ marginBottom: 16 }}>
        <label className="label" htmlFor={`in-ctx-name-${context.id}`}>Название контекста</label>
        <input
          id={`in-ctx-name-${context.id}`}
          className="text"
          type="text"
          value={context.name || ''}
          onChange={e => onChange({ ...context, name: e.target.value })}
          placeholder="Например: заявки на доступ"
          style={{ width: '100%', maxWidth: 400 }}
        />
      </div>

      <div style={{ marginBottom: 16 }}>
        <label className="label" htmlFor={`in-ctx-categories-${context.id}`}>
          Категории проектов
        </label>
        {categories.length === 0 && <div style={hintStyle}>Категорий проектов в инстансе нет.</div>}
        {categories.length > 0 && (
          <ItemPicker
            id={`in-ctx-categories-${context.id}`}
            items={categories}
            selected={chosenCategories}
            labels={CATEGORY_LABELS}
            onAdd={value => setCategories([...chosenCategories, value])}
            onRemove={value => setCategories(chosenCategories.filter(c => c !== value))}
            placeholder="Начните вводить название категории"
            chosenText="Категория уже выбрана."
          />
        )}
        <div style={hintStyle}>
          Явное назначение проекта имеет приоритет над категорией.
          {overrides.map(p => <div key={p.value}>{p.label} — назначен явно в «{
            contexts.find(c => c.projects?.includes(p.value))?.name || 'Новый контекст'}»</div>)}
        </div>
      </div>

      <div style={{ marginBottom: 16 }}>
        <div style={{ fontWeight: 600, marginBottom: 6 }}>Service Desk</div>
        {sdProjects.length === 0 && <div style={hintStyle}>Service Desk-проекты не найдены.</div>}
        <div className="in-check-grid">
          {sdProjects.map(p => (
            <label key={p.value} className="in-check">
              <input
                type="checkbox"
                checked={selected.includes(p.value) || viaCategory.has(p.value)}
                disabled={viaCategory.has(p.value)}
                onChange={e => setSelected(e.target.checked
                  ? [...selected, p.value]
                  : selected.filter(k => k !== p.value))}
              />
              <span>
                {p.label}
                {viaCategory.has(p.value) && <span className="in-check-note"> через категорию</span>}
              </span>
            </label>
          ))}
        </div>
      </div>

      <div>
        <div style={{ fontWeight: 600, marginBottom: 6 }}>Остальные проекты</div>
        <ItemPicker
          id={`in-ctx-projects-${context.id}`}
          items={projects}
          selected={otherSelected}
          labels={labels}
          onAdd={key => setSelected([...selected, key])}
          onRemove={key => setSelected(selected.filter(k => k !== key))}
          placeholder="Начните вводить ключ или название проекта"
          chosenText="Проект уже выбран."
        />
        {otherViaCategory.length > 0 && (
          <div style={{ ...hintStyle, marginTop: 6 }}>
            Через категории также включены: {otherViaCategory.map(key => labels[key] || key).join(', ')}
          </div>
        )}
      </div>

      <div style={{ marginTop: 16 }}>
        <button type="button" className="aui-button aui-button-link" style={{ padding: 0 }}
                onClick={onRemove}>
          Удалить контекст
        </button>
        <div style={hintStyle}>
          Его проекты вернутся в «Остальные проекты», а настройки действий контекста пропадут.
        </div>
      </div>
    </fieldset>
  );
}
