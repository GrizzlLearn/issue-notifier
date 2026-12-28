import React from 'react';
import { PAGE_DATA, PROJECT_LABELS, hintStyle, validCommentHours, selectedProjectStatuses } from '../adminData';
import ProjectStatusesField from '../recipients/ProjectStatusesField';
import { portalSources } from '../recipients/recipientUtils';
import RecipientLinks from '../recipients/RecipientLinks';
import RecipientsField from '../recipients/RecipientsField';
import { weekdays } from './rules';
import TemplateFields, { activeChannels } from '../templates/TemplateFields';

const row = { display: 'flex', flexWrap: 'wrap', gap: 16, alignItems: 'center', margin: '12px 0' };

/** Редактирует расписание, получателей и шаблоны одной рассылки. */
export default function RuleEditor({ rule, patch, selected, values, remove, copy }) {
  // Все расписания используют один набор полей шаблона. Периодичность берём
  // из правила, поэтому выбор monthlySummary здесь не задаёт частоту отправки.
  const action = PAGE_DATA.actions.find(a => a.key === 'monthlySummary');
  const liveChannels = activeChannels(action, values).map(ch => ch.subjectKey
    ? { ...ch, subjectDefault: rule.name } : ch);
  // TemplateFields обращается к полям по ключам действия, а правило хранит тексты
  // по каналам и тему отдельно. Обратное преобразование выполняет updateTemplate.
  const templateValues = { 'delivery.requiredChannel': values['delivery.requiredChannel'] };
  for (const ch of liveChannels) {
    templateValues[ch.templateKey] = rule.templates[ch.channel];
    if (ch.subjectKey) templateValues[ch.subjectKey] = rule.subject;
  }
  // Редактор передаёт ключ поля, а правило хранит тексты по каналам. Тема письма
  // лежит отдельно, поэтому её изменение не должно заменять тело письма.
  function updateTemplate(key, text) {
    const ch = liveChannels.find(item => item.templateKey === key);
    if (ch) patch({ templates: { ...rule.templates, [ch.channel]: text } });
    else if (liveChannels.some(item => item.subjectKey === key)) patch({ subject: text });
  }
  const needsPortal = portalSources(rule).length > 0;
  // Пока статусы не выбраны, предлагаем поля всех проектов контекста. Затем
  // ограничиваем выбор полями проектов, участвующих в рассылке.
  const activeProjects = selected.filter(key => selectedProjectStatuses(key, rule.statuses).length);
  // В форме периодичность выбирают одним списком. В сохранённом правиле она
  // кодируется двумя числами, где ноль означает отсутствие ограничения.
  const repeat = rule.weekday ? 'week' : rule.day ? 'month' : 'day';
  return (
    <div className="in-action-body">
      <div style={row}>
        <label>Название <input className="text" value={rule.name} onChange={e => patch({ name: e.target.value })} /></label>
        <label className="in-check"><input type="checkbox" checked={rule.enabled}
          onChange={e => patch({ enabled: e.target.checked })} />Включить рассылку</label>
      </div>
      <div style={row}>
        <label>Повтор <select className="select" value={repeat}
          onChange={e => patch({ day: e.target.value === 'month' ? 1 : 0, weekday: e.target.value === 'week' ? 1 : 0 })}>
          <option value="day">Ежедневно</option>
          <option value="week">Еженедельно</option>
          <option value="month">Ежемесячно</option>
        </select></label>
        {repeat === 'week' && <label>День недели <select className="select" value={rule.weekday}
          onChange={e => patch({ weekday: Number(e.target.value) })}>
          {weekdays.map((name, i) => <option key={name} value={i + 1}>{name}</option>)}
        </select></label>}
        {repeat === 'month' && <label>Число месяца <select className="select" value={rule.day}
          onChange={e => patch({ day: Number(e.target.value) })}>
          {Array.from({ length: 31 }, (_, i) => <option key={i} value={i + 1}>{i + 1}</option>)}
        </select></label>}
        <label>Время Jira <input type="time" required value={rule.time} onChange={e => patch({ time: e.target.value })} /></label>
        {rule.day > 28 && <span style={hintStyle}>В месяце без этого числа запуск пропускается.</span>}
      </div>
      {needsPortal && <p>Укажите ID портала в строке каждого выбранного проекта.</p>}
      <ProjectStatusesField digest selected={selected} labels={PROJECT_LABELS} statuses={PAGE_DATA.statuses}
        map={rule.statuses} onChange={statuses => patch({ statuses })} portals={needsPortal ? rule.portalIds : null}
        setPortal={(key, id) => patch({ portalIds: { ...rule.portalIds, [key]: id } })} />
      <fieldset style={{ border: 0, padding: 0, margin: '12px 0' }}>
        <legend><strong>Дополнительные условия</strong></legend>
        <div style={row}>
          <label className="in-check">
            <input type="checkbox" checked={Boolean(rule.missingComment)}
              onChange={e => patch({ missingComment: e.target.checked,
                commentHours: validCommentHours(rule.commentHours) ? rule.commentHours ?? 24 : 24 })} />
            Только задачи без комментария исполнителя
          </label>
          {rule.missingComment && (
            <label>Период проверки, ч{' '}
              <input className="text" type="number" min="1" step="1" required style={{ width: 90 }}
                value={rule.commentHours ?? 24} aria-invalid={!validCommentHours(rule.commentHours)}
                onChange={e => patch({ commentHours: e.target.value === '' ? '' : Number(e.target.value) })} />
            </label>
          )}
        </div>
        {rule.missingComment && !validCommentHours(rule.commentHours) && (
          <div className="in-field-error">Укажите положительное целое число часов.</div>
        )}
        <div style={hintStyle}>
          {rule.missingComment
            ? 'Среди задач в выбранных статусах проверяются публичные и внутренние комментарии текущего исполнителя за указанный период. Задачи без исполнителя пропускаются.'
            : 'В рассылку попадут все доступные получателю задачи в выбранных статусах.'}
        </div>
      </fieldset>
      <RecipientsField raw={rule.recipients} projects={activeProjects.length ? activeProjects : selected}
        onChange={recipients => patch({ recipients, portalRecipients: portalSources({ ...rule, recipients }) })} />
      <RecipientLinks rule={rule} patch={patch} />
      <TemplateFields digest action={action} channels={liveChannels} prefix="digest"
        values={templateValues} setValue={updateTemplate} />
      <div style={row}>
        <button type="button" className="aui-button" onClick={copy}>Создать копию</button>
        <button type="button" className="aui-button aui-button-link" onClick={remove}>Удалить рассылку</button>
      </div>
    </div>
  );
}
