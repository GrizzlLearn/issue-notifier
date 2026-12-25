import React, { useState, useEffect, useRef } from 'react';
import { getAdminSettings, saveAdminSettings, getContexts, saveContexts } from '../api';
import { DEFAULT_CONTEXT, visibleActions } from './adminData';
import ChannelsTab, { SECTIONS } from './ChannelsTab';
import TestingTab from './TestingTab';
import DiagnosticsTab from './DiagnosticsTab';

const ContextsTab = React.lazy(() => import(/* webpackChunkName: "admin-contexts" */ './ContextsTab'));
const DigestsTab = React.lazy(() => import(/* webpackChunkName: "admin-actions" */ './DigestsTab'));
const ActionsTab = React.lazy(() => import(/* webpackChunkName: "admin-actions" */ './ActionsTab'));
const AboutTab = React.lazy(() => import(/* webpackChunkName: "admin-about" */ './AboutTab'));
const UsersTab = React.lazy(() => import(/* webpackChunkName: "admin-users" */ './UsersTab'));
const FailedNotificationsTab = React.lazy(() => import(/* webpackChunkName: "admin-queue" */ './FailedNotificationsTab'));

// Ошибка загрузки отдельного файла не должна сбрасывать несохранённые настройки.
class TabBoundary extends React.Component {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }

  render() {
    if (this.state.failed) {
      return <div role="alert">Не удалось открыть вкладку. Сохраните изменения и обновите страницу.</div>;
    }
    return <React.Suspense fallback={<div role="status">Загрузка…</div>}>{this.props.children}</React.Suspense>;
  }
}

// Проверяем шаблоны до отправки: сервер отвечает 400 с именем ключа вроде
// action.closed.template.mattermost, а поле при этом может быть на другой вкладке.
function templateErrors(values, context) {
  const templates = context.templates || {};
  const errors = {};
  visibleActions(values, context).forEach(action => {
    (action.channels || []).forEach(ch => {
      if (ch.channel === values['delivery.requiredChannel']
          && context.actions?.[action.key]?.enabled) {
        const label = action.title + ' · ' + ch.channel;
        if (!(templates[ch.templateKey] || '').trim()) errors[ch.templateKey] = label + ' — заполните основной шаблон';
        if (ch.templateKeyNoText && !(templates[ch.templateKeyNoText] || '').trim()) {
          errors[ch.templateKeyNoText] = label + ' — заполните шаблон без текста комментария';
        }
      }
      [ch.templateKey, ch.templateKeyNoText, ch.subjectKey].filter(Boolean).forEach(key => {
        const unknown = [...new Set([...(templates[key] || '').matchAll(
          /\{(author|assignee|reporter|recipient)}\.?\{(displayName|email|username)}|\{(\w+(?:\.\w+)?)}/g
        )].map(m => m[1] ? m[1] + '.' + m[2] : m[3]))]
          .filter(name => !action.placeholders.includes(name));
        if (unknown.length) {
          errors[key] = 'Неизвестные плейсхолдеры: ' + unknown.map(n => '{' + n + '}').join(', ');
        }
      });
    });
  });
  return errors;
}

// Перед отправкой убираем read-only .isSet ключи и пустые секреты
// (пустое значение секрета означает «не менять», см. AdminSettingsResource).
function buildPayload(values, saved) {
  const changes = Object.fromEntries(
    Object.entries(values).filter(([key, val]) => {
      if (key.endsWith('.isSet')) return false;
      // При первой установке выключенный режим ещё не записан в БД.
      // Сохранение списка само по себе не должно открыть доступ.
      if (key === 'access.disabled' && values['access.userKeys'] !== saved['access.userKeys']) return true;
      if ((key + '.isSet') in values && !val) return false;
      // ключ, которого админ не касался, не отправляем: иначе параллельная
      // правка другого администратора затиралась бы этим снимком
      return saved[key] !== val;
    })
  );
  // Проверяем всю группу даже при правке одного поля в старой вкладке.
  const access = ['access.disabled', 'access.all', 'access.userKeys'];
  if (access.some(key => key in changes)) {
    access.forEach(key => { changes['expected.' + key] = saved[key]; });
  }
  return changes;
}

export default function AdminApp() {
  const [values, setValues] = useState({});
  const [tab, setTab] = useState('channels');
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState(null);
  const [success, setSuccess] = useState(false);
  const successTimerRef = useRef(null);
  // снимок сохранённых значений: по нему считаем, что менять на сервере и
  // предупреждать ли об уходе со страницы
  const [saved, setSaved] = useState({});
  // каналы, по которым проверка прошла в этом сеансе: включить канал без неё
  // нельзя, иначе настройку сохраняют «на глаз» и уведомления молча не уходят
  const [checks, setChecks] = useState({});
  // контексты живут отдельным эндпоинтом и правятся списком целиком
  const [contexts, setContexts] = useState([]);
  const [savedContexts, setSavedContexts] = useState('');
  const [contextsEtag, setContextsEtag] = useState(null);

  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    Promise.all([getAdminSettings(controller.signal), getContexts(controller.signal)])
      .then(([data, ctx]) => {
        if (controller.signal.aborted) return;
        if (!ctx.etag || !Array.isArray(ctx.contexts)) throw new Error('Не удалось получить версию контекстов');
        setValues(data);
        setSaved(data);
        setContexts(ctx.contexts);
        setSavedContexts(JSON.stringify(ctx.contexts));
        setContextsEtag(ctx.etag);
        setLoading(false);
      })
      .catch(e => {
        if (e.name !== 'AbortError') { setError(e.message); setLoading(false); }
      });
    return () => {
      controller.abort();
      clearTimeout(successTimerRef.current);
    };
  }, [attempt]);

  const payload = buildPayload(values, saved);
  const contextsDirty = JSON.stringify(contexts) !== savedContexts;
  const dirty = !!contextsEtag && (Object.keys(payload).length > 0 || contextsDirty);
  const errors = Object.fromEntries(contexts.map(c => [c.id, templateErrors(values, c)]));
  const templateMessages = contexts.flatMap(c => Object.values(errors[c.id]).map(message =>
    (c.id === DEFAULT_CONTEXT ? 'Остальные проекты' : c.name || 'Новый контекст') + ' — ' + message));

  // Форма длинная, уход по F5 или меню Jira унёс бы её молча
  useEffect(() => {
    if (!dirty) return undefined;
    function warn(e) { e.preventDefault(); e.returnValue = ''; }
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);

  async function handleSave() {
    if (templateMessages.length > 0) {
      setTab('actions');
      setError(templateMessages[0]);
      return;
    }
    // Пустое нажатие «Добавить контекст» не блокирует сохранение других вкладок.
    const contextsToSave = contexts.filter(c => !(c.id.startsWith('new-')
      && !(c.name || '').trim()
      && !(c.projects || []).length && !(c.categories || []).length
      && !c.digests?.length && !Object.keys(c.actions || {}).length && !Object.keys(c.closedStatuses || {}).length));
    const nameless = contextsToSave.find(c => c.id !== DEFAULT_CONTEXT && !(c.name || '').trim());
    if (nameless) {
      setTab('projects');
      setError('У контекста не задано название — вкладка «Контексты проектов».');
      return;
    }
    const required = values['delivery.requiredChannel'];
    const enabled = SECTIONS.filter(s => values[s.channel.toLowerCase() + '.enabled'] === 'true');
    if ((required || enabled.length) && !enabled.some(s => s.channel === required)) {
      setTab('channels');
      setError('Выберите обязательный канал из включённых каналов доставки.');
      return;
    }
    // проверяем только те каналы, которые включают прямо сейчас: уже включённый
    // и сохранённый канал не должен требовать проверки на каждую правку
    const untested = SECTIONS.filter(section => section.channel
      && values[`${section.channel.toLowerCase()}.enabled`] === 'true'
      && saved[`${section.channel.toLowerCase()}.enabled`] !== 'true'
      && !checks[section.channel]?.ok);
    if (untested.length > 0) {
      setTab('channels');
      setError(`Отправьте проверку перед включением: ${untested.map(s => s.title).join(', ')}.`);
      return;
    }
    setSaving(true); setError(null); setSuccess(false);
    try {
      // Когда меняются и контексты, и общие настройки, отправляем их одним запросом.
      // Для следующей правки берём список и ETag из одного ответа сервера.
      if (contextsDirty) {
        const fresh = await saveContexts(contextsToSave, contextsEtag, payload);
        setContexts(fresh.contexts);
        setSavedContexts(JSON.stringify(fresh.contexts));
        setContextsEtag(fresh.etag);
      } else if (Object.keys(payload).length > 0) {
        await saveAdminSettings(payload);
      }
      // секреты сервер обратно не отдаёт: помечаем их установленными и чистим поля,
      // иначе введённый токен ушёл бы ещё раз при следующем сохранении
      const next = { ...values };
      Object.keys(values).filter(k => k.endsWith('.isSet')).forEach(isSetKey => {
        const secretKey = isSetKey.slice(0, -'.isSet'.length);
        if (values[secretKey]) { next[isSetKey] = 'true'; next[secretKey] = ''; }
      });
      setValues(next);
      setSaved(next);
      setSuccess(true);
      clearTimeout(successTimerRef.current);
      successTimerRef.current = setTimeout(() => setSuccess(false), 2500);
    } catch (e) {
      setError(e.message);
    } finally {
      setSaving(false);
    }
  }

  function setValue(key, val) {
    const affected = SECTIONS.find(section =>
      section.fields.some(field => field.type !== 'checkbox' && field.key === key)
      || (section.channel === 'MATTERMOST'
        && ['testing.environment', 'testing.stripPrefix', 'testing.prefix'].includes(key)));
    if (affected) setChecks(prev => ({ ...prev, [affected.channel]: undefined }));
    setValues(prev => {
      const next = { ...prev, [key]: val };
      const channel = SECTIONS.find(s => s.channel.toLowerCase() + '.enabled' === key);
      if (channel && val === 'true' && !next['delivery.requiredChannel']) {
        next['delivery.requiredChannel'] = channel.channel;
      }
      return next;
    });
  }

  function handleCancel() {
    setValues(saved);
    setContexts(JSON.parse(savedContexts));
    setChecks({});
    setError(null);
    setSuccess(false);
    clearTimeout(successTimerRef.current);
  }

  if (loading) return <div className="in-loading">Загрузка…</div>;

  if (!contextsEtag) return <div role="alert">{error}
    <button type="button" className="aui-button" onClick={() => {
      setLoading(true); setError(null); setAttempt(n => n + 1);
    }}>Повторить загрузку</button>
  </div>;

  // порядок совпадает со сценарием настройки: подключить канал, отметить
  // проекты, включить действия
  const tabs = [['channels', 'Каналы'], ['users', 'Пользователи'], ['projects', 'Контексты проектов'], ['actions', 'Действия'], ['digests', 'Рассылки'],
    ['queue', 'Очередь'], ['diagnostics', 'Диагностика'], ['testing', 'Тестирование'], ['about', 'Информация']];

  return (
    <div className="in-admin-wrap">
      <h2>Настройки Issue Notifier</h2>

      {/* своя раскладка вкладок: AUI стилизует .menu-item a, а ссылка на "#"
          дёргала hash страницы и не давала доступной кнопки */}
      <div>
        <div className="in-tabs" role="tablist" aria-label="Разделы Issue Notifier">
          {tabs.map(([id, label]) => (
            <button
              key={id}
              type="button"
              role="tab"
              id={`in-admin-tab-${id}`}
              aria-selected={tab === id}
              aria-controls={`in-admin-panel-${id}`}
              className={'in-tab' + (tab === id ? ' in-active' : '')}
              onClick={() => setTab(id)}
            >{label}</button>
          ))}
        </div>

        <fieldset disabled={saving} style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}
          className="in-tab-panel"
          role="tabpanel"
          id={`in-admin-panel-${tab}`}
          aria-labelledby={`in-admin-tab-${tab}`}
        >
          <TabBoundary key={tab}>
            {tab === 'digests' && <DigestsTab contexts={contexts} setContexts={setContexts} values={values} />}
            {tab === 'actions' && (
              <ActionsTab values={values} setValue={setValue} contexts={contexts}
                          setContexts={setContexts} errors={errors} />
            )}
            {tab === 'about' && <AboutTab />}
            {tab === 'users' && <UsersTab values={values} setValue={setValue} />}
            {tab === 'projects' && <ContextsTab contexts={contexts} setContexts={setContexts} />}
            {tab === 'queue' && <FailedNotificationsTab />}
            {tab === 'testing' && <TestingTab values={values} setValue={setValue} />}
            {tab === 'diagnostics' && <DiagnosticsTab values={values} setValue={setValue} />}
            {tab === 'channels' && (
              <ChannelsTab values={values} setValue={setValue}
                           checks={checks} setChecks={setChecks} />
            )}
          </TabBoundary>
        </fieldset>
      </div>

      {/* строка действий липнет к низу: страница длинная, иначе баннер и кнопка
          оказываются в разных концах экрана */}
      {tab !== 'queue' && tab !== 'about' && <div className="in-admin-actions">
        <button type="button" className="aui-button aui-button-primary" onClick={handleSave}
                disabled={saving || !dirty}>
          {saving ? 'Сохранение…' : 'Сохранить'}
        </button>
        <button type="button" className="aui-button" onClick={handleCancel}
                disabled={saving || !dirty || !savedContexts}>
          Отменить изменения
        </button>
        {error && <span className="in-admin-status is-error">{error}</span>}
        {!error && success && <span className="in-admin-status is-success">Сохранено</span>}
        {!error && !success && !dirty && <span className="in-admin-status">Изменений нет</span>}
        {!error && !success && dirty && templateMessages.length > 0 && (
          <span className="in-admin-status is-error">Шаблоны с ошибками: {templateMessages.length}</span>
        )}
      </div>}
    </div>
  );
}
