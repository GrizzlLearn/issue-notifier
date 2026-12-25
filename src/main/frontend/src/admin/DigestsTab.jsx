import React, { useState, useEffect } from 'react';
import { getDigestHistory } from '../api';
import { PAGE_DATA, DEFAULT_CONTEXT, PROJECT_LABELS, contextProjects, hintStyle, selectedProjectStatuses } from './adminData';
import { RecipientsField, ProjectStatusesField, RecipientLinks, portalSources } from './RecipientFields';
import { examples } from './TemplateHelp';
import TemplateFields, { activeChannels } from './TemplateFields';

const weekdays = ['Понедельник', 'Вторник', 'Среда', 'Четверг', 'Пятница', 'Суббота', 'Воскресенье'];

// В правиле ноль означает, что соответствующая часть расписания не задана.
// Два нуля дают ежедневный запуск. Дни недели нумеруются с понедельника (1).
function scheduleLabel(rule) {
  if (rule.weekday) return 'Еженедельно · ' + weekdays[rule.weekday - 1];
  return rule.day ? rule.day + '-го числа каждого месяца' : 'Ежедневно';
}

const channels = { MATTERMOST: 'Mattermost', TELEGRAM: 'Telegram', EMAIL: 'Email' };
const row = { display: 'flex', flexWrap: 'wrap', gap: 16, alignItems: 'center', margin: '12px 0' };

// Заполняем даже выключенные каналы, чтобы при их подключении у правила уже
// был пример текста. Саму рассылку администратор включает отдельно.
export function createRule(preset) {
  const action = PAGE_DATA.actions.find(a => a.key === preset);
  const monthly = preset === 'monthlySummary';
  const templates = {};
  for (const channel of Object.keys(channels)) {
    const example = action ? examples(action, { channel, templateKey: 'body' })[0][2]
      : 'Здравствуйте, {recipient}!\n\n{list_of_tasks}';
    templates[channel] = example.replace(/\n/g, channel === 'EMAIL' ? '<br>' : '\n');
  }
  return {
    name: action?.title || 'Новая рассылка', enabled: false, day: monthly ? 1 : 0, weekday: 0, time: '10:00',
    recipients: monthly ? 'reporter' : 'assignee', portalRecipients: monthly ? ['reporter'] : [], missingComment: preset === 'dailyReminder',
    statuses: {}, portalIds: {}, templates, subject: '',
  };
}

function RuleEditor({ rule, patch, selected, values, remove, copy }) {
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
  function updateTemplate(key, text) {
    const ch = liveChannels.find(item => item.templateKey === key);
    if (ch) patch({ templates: { ...rule.templates, [ch.channel]: text } });
    else if (liveChannels.some(item => item.subjectKey === key)) patch({ subject: text });
  }
  const needsPortal = portalSources(rule).length > 0;
  // Пока статусы не выбраны, предлагаем поля всех проектов контекста. Затем
  // ограничиваем выбор полями проектов, участвующих в рассылке.
  const activeProjects = selected.filter(key => selectedProjectStatuses(key, rule.statuses).length);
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
      <div style={row}>
        <label>Какие задачи включать <select className="select" value={rule.missingComment ? 'missing' : 'all'}
          onChange={e => patch({ missingComment: e.target.value === 'missing' })}>
          <option value="all">Все в выбранных статусах</option>
          <option value="missing">Без комментария исполнителя за 24 часа</option>
        </select></label>
      </div>
      {rule.missingComment && <p>Проверяются публичные и внутренние комментарии текущего исполнителя. Задачи без исполнителя пропускаются.</p>}
      {needsPortal && <p>Укажите ID портала в строке каждого выбранного проекта.</p>}
      <ProjectStatusesField digest selected={selected} labels={PROJECT_LABELS} statuses={PAGE_DATA.statuses}
        map={rule.statuses} onChange={statuses => patch({ statuses })} portals={needsPortal ? rule.portalIds : null}
        setPortal={(key, id) => patch({ portalIds: { ...rule.portalIds, [key]: id } })} />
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

const outcomes = {
  DONE: 'Завершено', RETRY: 'Ожидает повтора', FAILED: 'Попытки исчерпаны',
  RUNNING: 'Выполняется', SUPERSEDED: 'Объединено с более поздним запуском',
};

function DigestHistory({ ruleId }) {
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  const [refresh, setRefresh] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setError('');
    getDigestHistory(ruleId, controller.signal)
      .then(data => { if (!controller.signal.aborted) setRows(data); })
      .catch(e => { if (!controller.signal.aborted) setError(e.message); });
    return () => controller.abort();
  }, [ruleId, refresh]);
  return <details>
    <summary>История запусков за 30 дней</summary>
    <button type="button" className="aui-button" onClick={() => setRefresh(n => n + 1)}>Обновить</button>
    {error ? <p role="alert">{error}</p> : !rows ? <p>Загрузка…</p> : !rows.length ? <p>Запусков пока нет.</p> :
      <table className="aui">
        <caption>Время в часовом поясе браузера</caption>
        <thead><tr><th>По расписанию</th><th>Последняя попытка</th><th>Попыток</th><th>Результат</th><th>Ошибок</th></tr></thead>
        <tbody>{rows.map(item => <tr key={item.scheduled}>
          <td>{new Date(item.scheduled).toLocaleString()}</td>
          <td>{item.attempts ? new Date(item.started).toLocaleString() : '—'}</td>
          <td>{item.attempts}</td><td>{outcomes[item.status] || item.status}</td><td>{item.errors}</td>
        </tr>)}</tbody>
      </table>}
  </details>;
}

export default function DigestsTab({ contexts, setContexts, values }) {
  const [contextId, setContextId] = useState(contexts[0]?.id);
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
      <p>После восстановления Jira плагин отправит одну актуальную сводку по каждому правилу с пропущенными запусками. При ошибке предусмотрено до шести попыток.</p>
      <p>Последний запуск правил на момент загрузки страницы — {values['digest.lastResult'] || 'нет данных'}.</p>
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
          {open === index && rule.id && <DigestHistory key={rule.id} ruleId={rule.id} />}
          {open === index && <RuleEditor rule={rule} selected={selected} values={values}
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
