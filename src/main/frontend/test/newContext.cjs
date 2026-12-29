// Проверяем начальные значения нового контекста. Копирование текста не должно переносить выбранные
// проекты или включать действия до их настройки.
const assert = require('node:assert/strict');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const action = key => ({ key, channels: [
  { channel: 'EMAIL', templateKey: key, templateKeyNoText: key + '.short', subjectKey: key + '.subject' },
  { channel: 'TELEGRAM', templateKey: key + '.tg' },
] });
const actions = [action('mention'), { ...action('externalMention'), jsmComment: true, mention: true },
  action('dailyReminder')];
const load = require('./helpers/loadFrontend.cjs')({ ISSUE_NOTIFIER_DATA: { actions, projects: [] } });
const { newContext } = load('admin/contexts/newContext');
const source = { id: 'default', projects: ['A'], categories: ['1'], digests: [{}],
  actions: { externalMention: { inheritTemplates: true, enabled: true, recipients: 'reporter' } },
  templates: { mention: 'Текст', 'mention.short': 'Кратко', 'mention.subject': 'Тема',
    'mention.tg': 'Чат', externalMention: 'Скрытый', dailyReminder: 'Рассылка' } };
const copy = newContext(source);
assert.equal(Object.keys(newContext().templates).length, 0);
assert.deepEqual(JSON.parse(JSON.stringify(copy)), { id: copy.id, name: '', projects: [], categories: [],
  actions: {}, closedStatuses: {}, templates: { mention: 'Текст', 'mention.short': 'Кратко',
    'mention.subject': 'Тема', 'mention.tg': 'Чат', externalMention: 'Текст',
    'externalMention.short': 'Кратко', 'externalMention.subject': 'Тема', 'externalMention.tg': 'Чат' } });
source.templates.mention = 'Правка';
copy.templates.externalMention = 'Копия';
assert.equal(copy.templates.mention, 'Текст');
assert.equal(source.templates.externalMention, 'Скрытый');
source.actions.externalMention.inheritTemplates = false;
assert.equal(newContext(source).templates.externalMention, 'Скрытый');
const html = renderToStaticMarkup(React.createElement(load('admin/contexts/ContextsTab').default,
  { contexts: [source, { ...copy, name: 'Поддержка' }] }));
assert.match(html, /Не копировать/);
assert.match(html, /value="default">Остальные проекты/);
assert.match(html, /value="new-\d+">Поддержка/);
