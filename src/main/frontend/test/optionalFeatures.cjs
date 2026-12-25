const assert = require('node:assert/strict');
const path = require('node:path');
const vm = require('node:vm');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const babel = require('@babel/core');

const actions = ['mention', 'commentAdded', 'assigned', 'closed'].map(key =>
  ({ key, title: key, channels: [], placeholders: [] }));
const data = {};
vm.runInNewContext(babel.transformFileSync(path.join(__dirname, '../src/admin/adminData.js'), {
  configFile: false, babelrc: false, presets: [require.resolve('@babel/preset-env')],
}).code, { exports: data, window: { ISSUE_NOTIFIER_DATA: { actions, statuses: [], projects: [] } } });
const compiled = babel.transformFileSync(path.join(__dirname, '../src/admin/ActionsTab.jsx'), {
  configFile: false, babelrc: false,
  presets: [require.resolve('@babel/preset-env'), require.resolve('@babel/preset-react')],
}).code;
const help = {};
vm.runInNewContext(babel.transformFileSync(path.join(__dirname, '../src/admin/TemplateHelp.jsx'), {
  configFile: false, babelrc: false,
  presets: [require.resolve('@babel/preset-env'), require.resolve('@babel/preset-react')],
}).code, { exports: help, require, URL, window: { location: { href: 'https://jira.example/admin' } } });
assert.equal(help.placeholderText('author.email'), '{author}.{email}');
const fields = {};
const modules = { react: React, './TemplateHelp': help, './adminData': data, './RecipientFields': fields };
function loadComponent(name, target) {
  const { code } = babel.transformFileSync(path.join(__dirname, '../src/admin/' + name + '.jsx'), {
    configFile: false, babelrc: false,
    presets: [require.resolve('@babel/preset-env'), require.resolve('@babel/preset-react')],
  });
  vm.runInNewContext(code, { exports: target, require: key => modules[key] });
}
loadComponent('RecipientFields', fields);
modules['./TemplateFields'] = {};
loadComponent('TemplateFields', modules['./TemplateFields']);
const tab = {};
vm.runInNewContext(compiled, { exports: tab, require: name => modules[name] });
const contexts = [{ id: 'default', actions: { commentAdded: { enabled: true } } }];
const render = values => renderToStaticMarkup(React.createElement(tab.default, { values, contexts, errors: {} }));
const initial = render({});
assert.equal(initial.match(/class="in-action"/g).length, 1);
assert.doesNotMatch(initial, /Изменения задач|Сохранённые правила/);
for (const action of actions.slice(1)) {
  const values = { ['features.' + action.key]: 'true' };
  assert.deepEqual(data.visibleActions(values).map(a => a.key), ['mention', action.key]);
  assert.equal(render(values).match(/class="in-action"/g).length, 2);
}
assert.match(render({ 'features.delegation': 'true' }), /Сохранённые правила/);
assert.match(render({ 'features.watchers': 'true' }), /Изменения задач/);

actions.push({ key: 'dailyReminder', title: 'Daily' }, { key: 'monthlySummary', title: 'Monthly' });
const digests = {};
loadComponent('DigestsTab', digests);
const daily = digests.createRule('dailyReminder');
const monthly = digests.createRule('monthlySummary');
assert.equal(daily.recipients, 'assignee');
assert.equal(daily.day, 0);
assert.equal(daily.missingComment, true);
assert.equal(monthly.day, 1);
assert.equal(fields.portalSources(monthly).join(','), 'reporter');
assert.equal(fields.portalSources({ recipients: 'reporter,creator', portal: true }).length, 2);
assert.equal(fields.portalSources({ recipients: 'assignee', portalRecipients: ['reporter'] }).length, 0);
assert.equal(monthly.recipients, 'reporter');
for (const rule of [daily, monthly, digests.createRule()]) {
  assert.equal(rule.enabled, false);
  for (const body of Object.values(rule.templates)) {
    assert.ok(body.includes('{recipient}'));
    assert.ok(body.includes('{list_of_tasks}'));
  }
}
contexts[0].digests = [daily, monthly, { ...daily, weekday: 5 }];
const html = renderToStaticMarkup(React.createElement(digests.default, { contexts, values: {} }));
assert.match(html, /Еженедельно · Пятница в 10:00/);
assert.match(html, /Ежедневно в 10:00/);
assert.match(html, /1-го числа каждого месяца в 10:00/);
assert.doesNotMatch(render({ 'features.dailyReminder': 'true' }), /Daily/);

data.PAGE_DATA.userFields = [
  { value: 'customfield_1', label: 'Общее поле', global: true, projects: [] },
  { value: 'customfield_5', label: 'Команда поддержки', projects: ['ITSD'] },
  { value: 'customfield_2', label: 'Команда поддержки', projects: ['SUP', 'ITSD'] },
  { value: 'customfield_3', label: 'Чужой проект', projects: ['ITSD2'] },
  { value: 'customfield_4', label: 'Без контекста', projects: [] },
];
const recipients = renderToStaticMarkup(React.createElement(fields.RecipientsField,
  { projects: ['ITSD'], raw: 'assignee' }));
assert.match(recipients, /Общее поле/);
assert.match(recipients, /Команда поддержки <span class="in-field-id" title="customfield_2">ID 2</);
assert.match(recipients, /Команда поддержки <span class="in-field-id" title="customfield_5">ID 5</);
assert.doesNotMatch(recipients, /Чужой проект|Без контекста/);
data.PAGE_DATA.projectStatuses = { ITSD: ['11'], DEV: ['12'] };
const statuses = renderToStaticMarkup(React.createElement(fields.ProjectStatusesField, {
  digest: true, selected: ['ITSD'], labels: {}, statuses: [{ value: '11', label: 'Reporter Review' }, { value: '12', label: 'DEV only', done: true }],
  map: { ITSD: ['12'] },
}));
assert.match(statuses, /Найти статус/);
assert.match(statuses, /Reporter Review/);
assert.doesNotMatch(statuses, /DEV only/);
assert.deepEqual(data.selectedProjectStatuses('DEV', { DEV: ['11', '12'] }), ['12']);
assert.deepEqual(data.selectedProjectStatuses('UNKNOWN', { UNKNOWN: ['11'] }), []);
assert.match(statuses, /Без них рассылка не отправится/);
for (const channel of ['TELEGRAM', 'MATTERMOST', 'EMAIL']) {
  const guide = renderToStaticMarkup(React.createElement(help.TemplateGuide, {
    action: { key: 'monthlySummary', placeholders: ['recipient', 'list_of_tasks'] },
    ch: { channel, templateKey: 'body', subjectKey: channel === 'EMAIL' ? 'subject' : null },
    values: {}, setValue() {},
  }));
  assert.match(guide, /Напоминание исполнителям/);
  assert.match(guide, /Сводка авторам/);
  assert.match(guide, /Вставить в пустое поле/);
  assert.doesNotMatch(guide, /\{assignee}/);
}

const catalog = [
  { channel: 'MATTERMOST', templateKey: 'mm' },
  { channel: 'TELEGRAM', templateKey: 'tg' },
  { channel: 'EMAIL', templateKey: 'mail', subjectKey: 'subject', subjectDefault: 'Тема' },
];
actions[0].channels = catalog;
const enabled = { 'mattermost.enabled': 'true', 'email.enabled': 'true', 'telegram.enabled': 'false' };
const activeHtml = render(enabled);
assert.match(activeHtml, /Mattermost/);
assert.match(activeHtml, /Тема письма/);
assert.doesNotMatch(activeHtml, /Telegram|default-tg/);
assert.match(activeHtml, /на вкладке «Каналы»/);
assert.match(render({}), /Нет активных каналов/);
assert.doesNotMatch(render({}), /<textarea/);
const shared = modules['./TemplateFields'];
const digestAction = { key: 'monthlySummary', channels: catalog, placeholders: ['recipient', 'list_of_tasks'] };
const digestHtml = renderToStaticMarkup(React.createElement(shared.default, {
  digest: true, prefix: 'digest', action: digestAction, channels: shared.activeChannels(digestAction, enabled),
  values: { mm: 'Первый текст', mail: 'Второй текст', tg: 'Скрытый текст', subject: 'Тема сводки' },
}));
assert.equal(digestHtml.match(/<textarea/g).length, 2);
assert.equal(digestHtml.match(/>Примеры</g).length, 3);
assert.match(digestHtml, /Первый текст/);
assert.match(digestHtml, /Второй текст/);
assert.match(digestHtml, /Тема сводки/);
assert.doesNotMatch(digestHtml, /Скрытый текст|Telegram/);

const links = renderToStaticMarkup(React.createElement(fields.RecipientLinks, {
  rule: { recipients: 'reporter,assignee,customfield_2', portalRecipients: ['reporter', 'customfield_2'] },
}));
assert.match(links, /Команда поддержки · ID 2/);
assert.equal(links.match(/<select/g).length, 3);
assert.equal(links.match(/<option selected="" value="portal"/g)?.length || links.match(/<option value="portal" selected=""/g)?.length, 2);
assert.match(links, /один раз со ссылкой на портал/);
