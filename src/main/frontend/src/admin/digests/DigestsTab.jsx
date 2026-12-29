import React, { useState } from 'react';
import { DEFAULT_CONTEXT, contextProjects } from '../adminData';
import DigestActions from './DigestActions';
import DigestHistory from './DigestHistory';
import RuleEditor from './RuleEditor';
import { scheduleLabel, createRule } from './rules';

/**
 * @param {Object} props Данные компонента.
 * @param props.contexts контексты проектов в текущей конфигурации
 * @param props.setContexts обработчик обновления списка контекстов
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.editMap обработчик перехода к привязке каналов к проектам
 * @param props.dirty есть ли в форме несохранённые изменения
 * @param props.etag версия конфигурации для проверки конкурентных изменений
 * @returns {React.ReactNode} вкладка управления правилами рассылок
 */
export default function DigestsTab({ contexts, setContexts, values, editMap, dirty, etag }) {
  const [contextId, setContextId] = useState(contexts[0]?.id);
  const [revision, refresh] = useState(0);
  const [open, setOpen] = useState(null);
  const context = contexts.find(c => c.id === contextId);
  if (!context) return <label>Выберите контекст после изменения списка проектов
    <select value="" onChange={e => { setOpen(null); setContextId(e.target.value); }}>
      <option disabled value="">Выберите контекст</option>
      {contexts.map(c => <option key={c.id} value={c.id}>
        {c.id === DEFAULT_CONTEXT ? 'Остальные проекты' : c.name}
      </option>)}
    </select>
  </label>;
  const rules = context.digests || [];
  const selected = contextProjects(context, contexts);
  // Правила принадлежат конкретному контексту. Записываем их в общий черновик,
  // чтобы переключение проектов до сохранения не сбрасывало изменения.
  /**
   * @param digests обновлённые правила текущего контекста
   */
  function update(digests) {
    setContexts(contexts.map(c => c === context ? { ...c, digests } : c));
  }
  /**
   * @param rule правило, которое добавляют в контекст
   */
  function add(rule) {
    update([...rules, rule]);
    setOpen(rules.length);
  }
  return (
    <fieldset className="in-section">
      <legend>Рассылки по расписанию</legend>
      <p>Правило может отправлять личные списки и сводки в каналы Mattermost. В личный список входят только доступные получателю задачи. Делегирование не применяется.</p>
      <p>После восстановления Jira плагин отправит одну актуальную сводку по каждому правилу с пропущенными запусками. При ошибке предусмотрено до шести попыток.</p>
      <p>Последний запуск правил на момент загрузки страницы — {values['digest.lastResult'] || 'нет данных'}.</p>
      <div className="in-digest-toolbar">
        <label htmlFor="digest-context">Контекст проектов</label>
        <div className="in-digest-controls">
          <select id="digest-context" className="select" value={context.id}
            onChange={e => { setContextId(e.target.value); setOpen(null); }}>
            {contexts.map(c => <option key={c.id} value={c.id}>
              {c.id === DEFAULT_CONTEXT ? 'Остальные проекты' : c.name} ({c.digests?.length || 0})
            </option>)}
          </select>
          <button type="button" className="aui-button aui-button-primary" onClick={() => add(createRule())}>+ Новая рассылка</button>
        </div>
        <span id="digest-presets">Из примера</span>
        <div className="in-digest-controls" role="group" aria-labelledby="digest-presets">
          <button type="button" className="aui-button" onClick={() => add(createRule('dailyReminder'))}>Напоминание исполнителям</button>
          <button type="button" className="aui-button" onClick={() => add(createRule('monthlySummary'))}>Сводка авторам</button>
        </div>
      </div>
      {!rules.length && <p>В этом контексте пока нет рассылок. Создайте правило с нуля или выберите пример.</p>}
      {rules.map((rule, index) => (
        <details key={context.id + index} className="in-action" open={open === index}>
          <summary className="in-action-head" onClick={e => { e.preventDefault(); setOpen(open === index ? null : index); }}>
            <span className="in-action-title">{rule.name || 'Без названия'}</span>
            <span>{scheduleLabel(rule)} в {rule.time}</span>
            <span className={'in-action-state' + (rule.enabled ? ' in-on' : '')}>{rule.enabled ? 'включена' : 'выключена'}</span>
          </summary>
          {open === index && <DigestActions rule={rule} contexts={contexts} contextId={context.id} values={values}
            dirty={dirty} etag={etag} refresh={() => refresh(n => n + 1)} />}
          {open === index && rule.id && <DigestHistory key={rule.id + revision} ruleId={rule.id} />}
          {open === index && <RuleEditor editMap={editMap} rule={rule} selected={selected} values={values}
            patch={patch => update(rules.map((item, i) => i === index ? { ...item, ...patch } : item))}
            copy={() => add({ ...rule, id: undefined, activeFrom: undefined, name: rule.name + ' (копия)', enabled: false })}
            remove={() => {
              if (window.confirm('Удалить рассылку «' + rule.name + '»?')) {
                update(rules.filter((_, i) => i !== index));
                setOpen(null);
              }
            }} />}
        </details>
      ))}
    </fieldset>
  );
}
