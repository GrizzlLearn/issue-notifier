import React from 'react';
import { PAGE_DATA, DEFAULT_CONTEXT, PROJECT_LABELS, hintStyle, contextProjects, visibleActions } from '../adminData';
import CopyTemplates from '../templates/CopyTemplates';
import ActionsPanel from './ActionsPanel';
import { contextAction } from './contextAction';
import IssueChangesSection from './IssueChangesSection';

// Положительный ключ: пустая настройка — не уведомляем (рассылка по всем полям шумная).
const WATCHERS_ENABLED_KEY = 'features.watchers';
const COMMENT_TEXT_MODE_KEY = 'comment.textMode';

// Режимы текста комментария — как CommentTextMode на бэкенде.
const COMMENT_TEXT_MODES = [
  ['hidden', 'Всегда без текста комментария', 'Текста не будет ни у кого.'],
  ['shown', 'Всегда с текстом', 'Текст получат все; личная настройка пользователя не спрашивается.'],
  ['user', 'Пусть каждый выбирает сам', 'В настройках пользователя появляется галка.'],
];

// Что включено в контексте — строкой в свёрнутой шапке, чтобы не раскрывать
// каждый контекст ради ответа «а тут что-нибудь настроено?».
function enabledActionTitles(context, actions) {
  return actions
    .filter(action => contextAction(context, action.key).enabled)
    .map(action => action.title);
}

// Эти ключи остаются в общем каталоге для примеров шаблонов. Сами правила
// администратор редактирует на вкладке «Рассылки».
function isDigest(action) {
  return ['dailyReminder', 'monthlySummary'].includes(action.key);
}

/** Объединяет общие переключатели и настройки действий по контекстам. */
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
          «Контексты проектов».
        </div>

        <CopyTemplates values={values} contexts={contexts} setContexts={setContexts} />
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
