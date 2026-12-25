import React from 'react';
import { RecipientsField, ProjectStatusesField, selectedRecipients } from './RecipientFields';
import TemplateFields, { activeChannels } from './TemplateFields';
import { visibleActions, PAGE_DATA, DEFAULT_CONTEXT, PROJECT_LABELS, contextProjects, hintStyle, selectedProjectStatuses } from './adminData';

// Положительный ключ: пустая настройка — не уведомляем (рассылка по всем полям шумная).
const WATCHERS_ENABLED_KEY = 'features.watchers';
const COMMENT_TEXT_MODE_KEY = 'comment.textMode';
const WATCHED_FIELDS_KEY = 'watchers.fields';

// Значения совпадают с константами WatchedFields на бэкенде: пустая настройка —
// все группы, снятые галки сохраняются отдельным значением 'none'.
// Третий элемент — подпись под галкой: сотрудник техподдержки не должен угадывать,
// что попадает в группу.
const FIELD_GROUPS = [
  ['description', 'Описание', 'Поле «Описание» задачи.'],
  ['custom', 'Кастомные поля',
    'Поля, созданные у вас в Администрирование → Поля задач: «Заказчик», «Тип обращения», '
    + 'а также Sprint, Epic Link, Story Points. Обычно самый шумный источник уведомлений.'],
  ['other', 'Прочие поля задачи',
    'Встроенные поля Jira, кроме описания: тема, статус, исполнитель, автор, приоритет, '
    + 'срок, метки, компоненты, версии, резолюция, вложения, связи задач, оценки времени.'],
];
const NO_FIELDS = 'none';

// Режимы текста комментария — как CommentTextMode на бэкенде.
const COMMENT_TEXT_MODES = [
  ['hidden', 'Всегда без текста комментария', 'Текста не будет ни у кого.'],
  ['shown', 'Всегда с текстом', 'Текст получат все; личная настройка пользователя не спрашивается.'],
  ['user', 'Пусть каждый выбирает сам', 'В настройках пользователя появляется галка.'],
];
const CLOSED_ACTION = 'closed';
const parseKeys = raw => (raw || '').split(',').filter(Boolean);

// Настройка действия в контексте; записи нет — действие выключено, как на бэкенде.
function contextAction(context, actionKey) {
  return (context.actions || {})[actionKey] || { enabled: false, recipients: '' };
}

// Действие в выбранном контексте: галка «уведомлять», получатели и шаблоны текста.
// Пока действие выключено, остальные его настройки задизейблены — иначе непонятно,
// работает ли уже настроенное.
function ActionsPanel({ actions, labels, context, contexts, statuses, values: globalValues, setContext, errors }) {
  // Старые контексты читают общие шаблоны. Правки сохраняем только в текущем
  // контексте, иначе они затронут и остальные проекты.
  const values = { ...globalValues, ...context.templates };
  function setValue(key, value) {
    setContext({ ...context, templates: { ...context.templates, [key]: value } });
  }

  const selected = contextProjects(context, contexts);
  const jsmProjects = selected.filter(key => PAGE_DATA.projects.some(p => p.value === key && p.serviceDesk));
  // При первом переключении задаём получателей, но оставляем действия выключенными.
  // Повторное переключение должно сохранить выбор администратора, включая пустой список.
  function splitComments(checked) {
    const next = { ...context.actions };
    for (const [key, recipients] of [['externalComment', 'reporter,assignee'], ['internalComment', 'assignee']]) {
      if (!next[key]) next[key] = { enabled: false, recipients };
    }
    setContext({ ...context, separateJsm: checked, actions: next });
  }

  function setAction(actionKey, patch) {
    const current = contextAction(context, actionKey);
    setContext({
      ...context,
      actions: { ...(context.actions || {}), [actionKey]: { ...current, ...patch } },
    });
  }

  return (
    <>
      {(jsmProjects.length > 0 || context.separateJsm) && (
        <div style={{ marginBottom: 12 }}>
          <label className="in-check">
            <input type="checkbox" checked={Boolean(context.separateJsm)}
              onChange={e => splitComments(e.target.checked)} />
            <span>Разделять внешние и внутренние комментарии JSM</span>
          </label>
          <div style={hintStyle}>
            {context.separateJsm
              ? 'Для JSM действуют только четыре отдельных правила комментариев. Включите нужные и заполните шаблоны. Общие правила комментариев продолжают работать в остальных проектах Jira.'
              : 'При включении появятся отдельные настройки упоминаний и новых комментариев для JSM.'}
          </div>
        </div>
      )}
      {actions.map(action => {
        const setting = contextAction(context, action.key);
        const enabled = setting.enabled;
        const liveChannels = activeChannels(action, values);
        const noTemplates = liveChannels.every(ch => !(values[ch.templateKey] || '').trim());
        const noRecipients = action.recipientsConfigurable
          && selectedRecipients(setting.recipients).length === 0;
        const noStatuses = action.key === CLOSED_ACTION
          && !selected.some(key => selectedProjectStatuses(key, context.closedStatuses || {}).length);

        const missingRequired = liveChannels.some(ch => ch.channel === values['delivery.requiredChannel']
          && (errors[ch.templateKey] || errors[ch.templateKeyNoText]));
        const broken = enabled && (noTemplates || missingRequired || noRecipients || noStatuses);

        return (
          // <details> вместо своего состояния: раскрытие, фокус и клавиатура —
          // штатное поведение браузера, а действий со временем станет больше
          <details key={action.key} className="in-action">
            <summary className="in-action-head">
              <span className="in-action-title">{action.title}</span>
              <span className={'in-action-state' + (enabled ? ' in-on' : '')}>
                {enabled ? 'уведомляем' : 'выключено'}
              </span>
              {broken && (
                <span className="in-action-warn" title="Уведомления по этому действию не отправятся">
                  не отправится
                </span>
              )}
            </summary>

            <div className="in-action-body">
              <div className="field-group" style={{ marginBottom: 12 }}>
                <label className="in-check">
                  <input
                    type="checkbox"
                    checked={enabled}
                    onChange={e => setAction(action.key, { enabled: e.target.checked })}
                  />
                  <span>Уведомлять в контексте «{context.name || 'Остальные проекты'}»</span>
                </label>
                {!enabled && (
                  <div style={hintStyle}>
                    Если хочешь настроить — включи эту опцию.
                  </div>
                )}
              </div>

              {action.key === 'assigned' && (
                <label className="in-check" style={{ marginBottom: 12 }}>
                  <input type="checkbox" disabled={!enabled} checked={Boolean(context.selfAssignment)}
                    onChange={e => setContext({ ...context, selfAssignment: e.target.checked })} />
                  <span>Уведомлять при назначении задачи на себя</span>
                </label>
              )}
              {action.jsmComment && (
                <p>{action.mention ? 'Получатели — пользователи, упомянутые через @. ' : ''}
                  Уведомления получают только пользователи с доступом к комментарию.
                  {action.key.startsWith('internal') && ' Делегирование отключено.'}</p>
              )}
              {action.key === 'mention' && (
                <div className="aui-message aui-message-warning" style={{ marginBottom: 12 }}>
                  В обычных проектах Jira при прямом упоминании без доступа к задаче отправляются только ключ и ссылка. В JSM проверяется доступ к комментарию.
                  Ограничения комментария по группе и роли сохраняются.
                </div>
              )}

              {enabled && liveChannels.length > 0 && noTemplates && (
                <div className="aui-message aui-message-warning" style={{ marginBottom: 12 }}>
                  Шаблоны не заданы — уведомления по этому действию не отправятся.
                </div>
              )}

              {enabled && noRecipients && (
                <div className="aui-message aui-message-warning" style={{ marginBottom: 12 }}>
                  Получатели не выбраны — уведомления по этому действию отправляться не будут.
                </div>
              )}

              {enabled && noStatuses && (
                <div className="aui-message aui-message-warning" style={{ marginBottom: 12 }}>
                  Выберите статусы хотя бы в одном проекте.
                </div>
              )}

              {action.recipientsConfigurable && (
                <RecipientsField
                  projects={action.jsmComment ? jsmProjects : selected}
                  raw={setting.recipients}
                  disabled={!enabled}
                  onChange={raw => setAction(action.key, { recipients: raw })}
                />
              )}

              {action.key === CLOSED_ACTION && (
                <ProjectStatusesField
                  labels={labels}
                  selected={selected}
                  statuses={statuses}
                  disabled={!enabled}
                  map={context.closedStatuses || {}}
                  onChange={map => setContext({ ...context, closedStatuses: map })}
                />
              )}

              <TemplateFields action={action} channels={liveChannels} prefix={context.id}
                values={values} setValue={setValue} errors={errors} readOnly={!enabled} />
            </div>
          </details>
        );
      })}
    </>
  );
}

// Отмеченные группы полей; пустая настройка — все группы, как на бэкенде.
function watchedGroups(values) {
  const chosen = parseKeys(values[WATCHED_FIELDS_KEY]);
  if (chosen.length === 0) {
    return FIELD_GROUPS.map(([value]) => value);
  }
  return chosen.filter(v => v !== NO_FIELDS);
}

// Рассылка наблюдателям об изменениях задач: общий выключатель и группы полей,
// которые считаются поводом для уведомления.
function IssueChangesSection({ values, setValue }) {
  const groups = watchedGroups(values);

  function toggleGroup(value, checked) {
    const next = checked ? [...groups, value] : groups.filter(v => v !== value);
    setValue(WATCHED_FIELDS_KEY, (next.length ? next : [NO_FIELDS]).join(','));
  }

  return (
    <fieldset className="in-section">
      <legend>Изменения задач</legend>
        <div style={{ marginTop: 10, marginLeft: 20 }}>
          <div className="label">Какие изменения считать поводом</div>
          {FIELD_GROUPS.map(([value, label, note]) => (
            <label key={value} className="in-check" style={{ marginBottom: 6 }}>
              <input
                type="checkbox"
                checked={groups.includes(value)}
                onChange={e => toggleGroup(value, e.target.checked)}
              />
              <span>{label}
                <span className="in-check-note" style={{ display: 'block' }}>{note}</span>
              </span>
            </label>
          ))}
          <div style={hintStyle}>
            Снятая галка убирает такие поля из сообщения; если после этого менять
            нечего — уведомление не отправляется. Комментарии сюда не входят — это
            отдельное действие ниже. На уведомления о действиях (назначение,
            закрытие) галки не влияют.
          </div>
          {groups.length === 0 && (
            <div className="aui-message aui-message-warning" style={{ marginTop: 8 }}>
              Ни одна группа полей не выбрана — уведомления об изменениях приходить не будут.
            </div>
          )}
        </div>
    </fieldset>
  );
}

// Что включено в контексте — строкой в свёрнутой шапке, чтобы не раскрывать
// каждый контекст ради ответа «а тут что-нибудь настроено?».
function enabledActionTitles(context, actions) {
  return actions
    .filter(action => contextAction(context, action.key).enabled)
    .map(action => action.title);
}

function isDigest(action) {
  return ['dailyReminder', 'monthlySummary'].includes(action.key);
}

export default function ActionsTab({ values, setValue, contexts, setContexts, errors }) {

  const options = [
    ...(PAGE_DATA.actions || []).filter(a => a.key !== 'mention' && !a.jsmComment && !isDigest(a)).map(a => [`features.${a.key}`, a.title]),
    [WATCHERS_ENABLED_KEY, 'Наблюдение за изменениями полей'],
    ['features.delegation', 'Делегирование уведомлений'],
  ];
  return (
    <>
      <fieldset className="in-section">
        <legend>Дополнительные функции</legend>
        <div style={hintStyle}>
          По умолчанию доступны только упоминания в комментариях. Включите нужные функции для всей Jira.
          Действия настраиваются ниже по контекстам. При отключении настройки сохраняются.
        </div>
        {options.map(([key, title]) => (
          <label key={key} className="in-check" style={{ marginTop: 6 }}>
            <input type="checkbox" checked={values[key] === 'true'}
                   onChange={e => setValue(key, String(e.target.checked))} />
            <span>{title}</span>
          </label>
        ))}
        {values['features.delegation'] === 'true' && <div style={hintStyle}>
          Пользователям доступна вкладка «Делегирование». Сохранённые правила с действующим сроком применяются снова.
        </div>}
      </fieldset>
      {values[WATCHERS_ENABLED_KEY] === 'true' && <IssueChangesSection values={values} setValue={setValue} />}

      <fieldset className="in-section">
        <legend>Текст комментариев</legend>
        {COMMENT_TEXT_MODES.map(([value, label, hint]) => (
          <label key={value} className="in-check" style={{ marginBottom: 4 }}>
            <input
              type="radio"
              name={COMMENT_TEXT_MODE_KEY}
              checked={values[COMMENT_TEXT_MODE_KEY] === value}
              onChange={() => setValue(COMMENT_TEXT_MODE_KEY, value)}
            />
            <span>{label}
              <span className="in-check-note" style={{ display: 'block' }}>{hint}</span>
            </span>
          </label>
        ))}
        <div style={hintStyle}>
          Настройка действует на все действия с текстом комментария во всех контекстах.
        </div>
      </fieldset>

      <fieldset className="in-section">
        <legend>Действия по контекстам</legend>
        <div style={{ ...hintStyle, marginBottom: 12 }}>
          Каждый контекст настраивается отдельно. Состав контекстов — на вкладке
          «Контекст проектов».
        </div>

        {contexts.map(context => {
          const actions = visibleActions(values, context);
          const enabled = enabledActionTitles(context, actions);
          const isDefault = context.id === DEFAULT_CONTEXT;
          const projects = contextProjects(context, contexts);

          return (
            // <details> вместо своего состояния: раскрытие, фокус и клавиатура —
            // штатное поведение браузера, а контекстов у админа может быть много
            <details key={context.id} className="in-context">
              <summary className="in-context-head">
                <span className="in-context-title">
                  {isDefault ? 'Остальные проекты' : (context.name || 'Новый контекст')}
                </span>
                <span className="in-context-scope">
                  {isDefault
                    ? 'проекты вне других контекстов'
                    : `проектов: ${projects.length}`}
                </span>
                <span className={'in-context-state' + (enabled.length ? ' in-on' : '')}>
                  {enabled.length ? enabled.join(', ') : 'ничего не включено'}
                </span>
              </summary>

              <div className="in-context-body">
                <ActionsPanel
                  actions={actions}
                  labels={PROJECT_LABELS}
                  context={context}
                  contexts={contexts}
                  statuses={PAGE_DATA.statuses}
                  values={values}
                  setContext={next => setContexts(contexts.map(c => (c.id === context.id ? next : c)))}
                  errors={errors[context.id]}
                />
              </div>
            </details>
          );
        })}
      </fieldset>
    </>
  );
}

