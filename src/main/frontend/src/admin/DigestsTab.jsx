import React, { useState } from 'react';
import { PAGE_DATA, DEFAULT_CONTEXT, PROJECT_LABELS, contextProjects, hintStyle } from './adminData';
import { RecipientsField, ProjectStatusesField } from './RecipientFields';
import { examples } from './TemplateHelp';

const weekdays = ['Понедельник', 'Вторник', 'Среда', 'Четверг', 'Пятница', 'Суббота', 'Воскресенье'];

function scheduleLabel(rule) {
  if (rule.weekday) return 'Еженедельно · ' + weekdays[rule.weekday - 1];
  return rule.day ? rule.day + '-го числа каждого месяца' : 'Ежедневно';
}

const channels = { MATTERMOST: 'Mattermost', TELEGRAM: 'Telegram', EMAIL: 'Email' };
const row = { display: 'flex', flexWrap: 'wrap', gap: 16, alignItems: 'center', margin: '12px 0' };

export function createRule(preset) {
  const action = PAGE_DATA.actions.find(a => a.key === preset);
  const monthly = preset === 'monthlySummary';
  const templates = {};
  for (const channel of Object.keys(channels)) {
    const example = action ? examples(action, { channel, templateKey: 'body' })[0][2]
      : 'Здравствуйте, {recipient}!\n\n{list_of_tasks}';
    templates[channel] = example.replace('{assignee}', '{recipient}').replace('{user}', '{recipient}')
      .replace(/\n/g, channel === 'EMAIL' ? '<br>' : '\n');
  }
  return {
    name: action?.title || 'Новая рассылка', enabled: false, day: monthly ? 1 : 0, weekday: 0, time: '10:00',
    recipients: monthly ? 'reporter' : 'assignee', portal: monthly, missingComment: preset === 'dailyReminder',
    statuses: {}, portalIds: {}, templates, subject: '',
  };
}

function RuleEditor({ rule, patch, selected, values, remove, copy }) {
  const [channel, setChannel] = useState(values['delivery.requiredChannel'] || 'MATTERMOST');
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
      <RecipientsField raw={rule.recipients} onChange={recipients => patch({ recipients })} />
      <div style={row}>
        <label>Какие задачи включать <select className="select" value={rule.missingComment ? 'missing' : 'all'}
          onChange={e => patch({ missingComment: e.target.value === 'missing' })}>
          <option value="all">Все в выбранных статусах</option>
          <option value="missing">Без комментария исполнителя за 24 часа</option>
        </select></label>
        <label>Куда ведёт ссылка <select className="select" value={rule.portal ? 'portal' : 'jira'}
          onChange={e => patch({ portal: e.target.value === 'portal' })}>
          <option value="jira">Задача в Jira</option><option value="portal">Заявка на портале JSM</option>
        </select></label>
      </div>
      {rule.missingComment && <p>Проверяются публичные и внутренние комментарии текущего исполнителя. Задачи без исполнителя пропускаются.</p>}
      {rule.portal && <p>Укажите ID портала в строке каждого выбранного проекта.</p>}
      <ProjectStatusesField digest selected={selected} labels={PROJECT_LABELS} statuses={PAGE_DATA.statuses}
        map={rule.statuses} onChange={statuses => patch({ statuses })} portals={rule.portal ? rule.portalIds : null}
        setPortal={(key, id) => patch({ portalIds: { ...rule.portalIds, [key]: id } })} />
      <div style={row}>
        <strong>Сообщение</strong>
        {Object.entries(channels).map(([key, title]) => (
          <button type="button" className={'aui-button' + (channel === key ? ' aui-button-primary' : '')}
            key={key} onClick={() => setChannel(key)}>{title}{values['delivery.requiredChannel'] === key ? ' *' : ''}</button>
        ))}
      </div>
      {channel === 'EMAIL' && <label>Тема письма <input className="text" value={rule.subject}
        placeholder={rule.name} onChange={e => patch({ subject: e.target.value })} /></label>}
      <textarea className="textarea" rows={8} style={{ width: '100%', maxWidth: 'none' }}
        aria-label={'Сообщение ' + channels[channel]} value={rule.templates[channel] || ''}
        onChange={e => patch({ templates: { ...rule.templates, [channel]: e.target.value } })} />
      <div style={hintStyle}>
        {'{recipient} — имя получателя, {list_of_tasks} — список задач со ссылками. '}
        {channel === 'MATTERMOST' ? 'Markdown. ' : 'HTML. '}
        * Обязательный канал. Пустой шаблон отключает отправку по дополнительному каналу.
      </div>
      <div style={row}>
        <button type="button" className="aui-button" onClick={copy}>Создать копию</button>
        <button type="button" className="aui-button aui-button-link" onClick={remove}>Удалить рассылку</button>
      </div>
    </div>
  );
}

export default function DigestsTab({ contexts, setContexts, values }) {
  const [contextId, setContextId] = useState(contexts[0]?.id);
  const [open, setOpen] = useState(null);
  const context = contexts.find(c => c.id === contextId) || contexts[0];
  if (!context) return null;
  const rules = context.digests || [];
  const selected = contextProjects(context, contexts);
  function update(digests) {
    setContexts(contexts.map(c => c === context ? { ...c, digests } : c));
  }
  function add(rule) {
    update([...rules, rule]);
    setOpen(rules.length);
  }
  return (
    <fieldset className="in-section">
      <legend>Рассылки по расписанию</legend>
      <p>Каждое правило формирует отдельный персональный список. Получатель видит только доступные ему задачи. Делегирование не применяется.</p>
      <div style={row}>
        <label>Контекст проектов <select className="select" value={context.id}
          onChange={e => { setContextId(e.target.value); setOpen(null); }}>
          {contexts.map(c => <option key={c.id} value={c.id}>
            {c.id === DEFAULT_CONTEXT ? 'Остальные проекты' : c.name} ({c.digests?.length || 0})
          </option>)}
        </select></label>
        <button type="button" className="aui-button aui-button-primary" onClick={() => add(createRule())}>+ Новая рассылка</button>
        <span>Из примера</span>
        <button type="button" className="aui-button" onClick={() => add(createRule('dailyReminder'))}>Напоминание исполнителям</button>
        <button type="button" className="aui-button" onClick={() => add(createRule('monthlySummary'))}>Сводка авторам</button>
      </div>
      {!rules.length && <p>В этом контексте пока нет рассылок. Создайте правило с нуля или выберите пример.</p>}
      {rules.map((rule, index) => (
        <details key={context.id + index} className="in-action" open={open === index}>
          <summary className="in-action-head" onClick={e => { e.preventDefault(); setOpen(open === index ? null : index); }}>
            <span className="in-action-title">{rule.name || 'Без названия'}</span>
            <span>{scheduleLabel(rule)} в {rule.time}</span>
            <span className={'in-action-state' + (rule.enabled ? ' in-on' : '')}>{rule.enabled ? 'включена' : 'выключена'}</span>
          </summary>
          {open === index && <RuleEditor rule={rule} selected={selected} values={values}
            patch={patch => update(rules.map((item, i) => i === index ? { ...item, ...patch } : item))}
            copy={() => add({ ...rule, name: rule.name + ' (копия)', enabled: false })}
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
