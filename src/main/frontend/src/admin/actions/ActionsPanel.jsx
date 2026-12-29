import React from 'react';
import { baseTemplateAction, PAGE_DATA, hintStyle, contextProjects, selectedProjectStatuses } from '../adminData';
import { contextAction } from './contextAction';
import ProjectStatusesField from '../recipients/ProjectStatusesField';
import { selectedRecipients } from '../recipients/recipientUtils';
import RecipientsField from '../recipients/RecipientsField';
import TemplateFields, { activeChannels } from '../templates/TemplateFields';

const CLOSED_ACTION = 'closed';

/**
 * Для каждого действия показываем получателей и шаблоны выбранного контекста.
 * При отключении сохраняем прежние значения и блокируем их редактирование.
 *
 * @param {Object} props Данные компонента.
 * @param props.actions действия, доступные для настройки
 * @param props.labels подписи элементов по ключам
 * @param props.context контекст, для которого действуют настройки
 * @param props.contexts контексты проектов в текущей конфигурации
 * @param props.statuses доступные статусы задач по проектам
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setContext обработчик обновления текущего контекста
 * @param props.errors ошибки проверки по ключам полей
 * @returns {React.ReactNode} настройки действий выбранного контекста
 */
export default function ActionsPanel({ actions, labels, context, contexts, statuses, values: globalValues, setContext, errors }) {
  // Старые контексты читают общие шаблоны. Правки сохраняем только в текущем
  // контексте, иначе они затронут и остальные проекты.
  const values = { ...globalValues, ...context.templates };
  /**
   * @param key ключ настройки
   * @param value новое значение
   */
  function setValue(key, value) {
    setContext({ ...context, templates: { ...context.templates, [key]: value } });
  }

  const selected = contextProjects(context, contexts);
  const jsmProjects = selected.filter(key => PAGE_DATA.projects.some(p => p.value === key && p.serviceDesk));
  // При первом переключении задаём получателей, но оставляем действия выключенными.
  // Повторное переключение должно сохранить выбор администратора, включая пустой список.
  /**
   * @param checked разделять ли внешние и внутренние комментарии JSM
   */
  function splitComments(checked) {
    const next = { ...context.actions };
    for (const [key, recipients] of [['externalComment', 'reporter,assignee'], ['internalComment', 'assignee']]) {
      if (!next[key]) next[key] = { enabled: false, recipients };
    }
    setContext({ ...context, separateJsm: checked, actions: next });
  }

  // При отключении меняем только признак активности. Если заменить всю запись, после повторного
  // включения придётся заново выбирать получателей.
  /**
   * @param actionKey ключ действия
   * @param patch изменения параметров действия
   */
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
        const base = baseTemplateAction(action);
        const inherited = base && setting.inheritTemplates;
        const source = inherited ? base : action;
        const liveChannels = activeChannels(source, values);
        const noTemplates = liveChannels.every(ch => !(values[ch.templateKey] || '').trim());
        const noRecipients = action.recipientsConfigurable
          && selectedRecipients(setting.recipients).length === 0;
        const noStatuses = action.key === CLOSED_ACTION
          && !selected.some(key => selectedProjectStatuses(key, context.closedStatuses || {}).length);

        const missingRequired = liveChannels.some(ch => ch.channel === values['delivery.requiredChannel']
          && (errors[ch.templateKey] || errors[ch.templateKeyNoText]));
        const broken = enabled && (noTemplates || missingRequired || noRecipients || noStatuses);

        return (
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

              {base && (
                <div className="field-group">
                  <label>
                    <input type="checkbox" checked={Boolean(inherited)} disabled={!enabled}
                      onChange={event => setAction(action.key, { inheritTemplates: event.target.checked })} />
                    {' '}Использовать шаблоны действия «{base.title}»
                  </label>
                  <div style={hintStyle}>Собственные шаблоны сохранятся. Получатели останутся прежними.</div>
                </div>
              )}
              {inherited ? (
                <details>
                  <summary>Общие шаблоны «{base.title}»</summary>
                  <p>Изменения затронут базовое действие и все действия, использующие его шаблоны в этом контексте.</p>
                  <TemplateFields action={source} channels={liveChannels} prefix={context.id + '-' + action.key}
                    values={values} setValue={setValue} errors={errors} readOnly={!enabled} />
                </details>
              ) : (
                <TemplateFields action={action} channels={liveChannels} prefix={context.id}
                  values={values} setValue={setValue} errors={errors} readOnly={!enabled} />
              )}
            </div>
          </details>
        );
      })}
    </>
  );
}
