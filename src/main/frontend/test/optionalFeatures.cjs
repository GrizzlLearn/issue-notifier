const assert = require('node:assert/strict');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');

const actions = ['mention', 'commentAdded', 'assigned', 'closed'].map(key =>
  ({ key, title: key, channels: [], placeholders: [] }));
const load = require('./helpers/loadFrontend.cjs')({
  ISSUE_NOTIFIER_DATA: { actions, statuses: [], projects: [] },
  location: { href: 'https://jira.example/admin' },
});
const data = load('admin/adminData');
const help = load('admin/templates/TemplateHelp');
assert.equal(help.placeholderText('author.email'), '{author}.{email}');
const { portalSources } = load('admin/recipients/recipientUtils');
const tab = load('admin/actions/ActionsTab');
const contexts = [{ id: 'default', actions: { commentAdded: { enabled: true } } }];
const render = values => renderToStaticMarkup(React.createElement(tab.default, { values, contexts, errors: { default: {} } }));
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
const digests = load('admin/digests/DigestsTab');
const { createRule } = load('admin/digests/rules');
const daily = createRule('dailyReminder');
const monthly = createRule('monthlySummary');
assert.equal(daily.recipients, 'assignee');
assert.equal(daily.day, 0);
assert.equal(daily.missingComment, true);
assert.equal(daily.commentHours, 24);
for (const value of [undefined, 1, 12, 24, 37, 48, 72]) assert.ok(data.validHours(value));
for (const value of ['', 0, -1, 1.5, 2147483648]) assert.equal(data.validHours(value), false);
assert.equal(monthly.day, 1);
assert.equal(portalSources(monthly).join(','), 'reporter');
assert.equal(portalSources({ recipients: 'reporter,creator', portal: true }).length, 2);
assert.equal(portalSources({ recipients: 'assignee', portalRecipients: ['reporter'] }).length, 0);
assert.equal(monthly.recipients, 'reporter');
for (const rule of [daily, monthly, createRule()]) {
  assert.equal(rule.enabled, false);
  for (const body of Object.values(rule.templates)) {
    assert.ok(body.includes('{recipient}'));
    assert.ok(body.includes('{list_of_tasks}'));
  }
}
contexts[0].digests = [daily, monthly, { ...daily, weekday: 5 }];
const html = renderToStaticMarkup(React.createElement(digests.default, { contexts, values: {} }));
assert.match(html, /aria-labelledby="digest-presets"><button[^>]*>Напоминание исполнителям<\/button><button[^>]*>Сводка авторам<\/button>/);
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
const recipients = renderToStaticMarkup(React.createElement(load('admin/recipients/RecipientsField').default,
  { projects: ['ITSD'], raw: 'assignee' }));
assert.match(recipients, /Общее поле/);
assert.match(recipients, /Команда поддержки <span class="in-field-id" title="customfield_2">ID 2</);
assert.match(recipients, /Команда поддержки <span class="in-field-id" title="customfield_5">ID 5</);
assert.doesNotMatch(recipients, /Чужой проект|Без контекста/);
data.PAGE_DATA.projectStatuses = { ITSD: ['11'], DEV: ['12'] };
const statuses = renderToStaticMarkup(React.createElement(load('admin/recipients/ProjectStatusesField').default, {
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
const shared = load('admin/templates/TemplateFields');
const digestAction = { key: 'monthlySummary', channels: catalog, placeholders: ['recipient', 'list_of_tasks'] };
const digestHtml = renderToStaticMarkup(React.createElement(shared.default, {
  digest: true, prefix: 'digest', action: digestAction, channels: shared.activeChannels(digestAction, enabled),
  values: { mm: 'Первый текст', mail: 'Второй текст', tg: 'Скрытый текст', subject: 'Тема сводки' },
}));
assert.equal(digestHtml.match(/<textarea/g).length, 2);
assert.equal(digestHtml.match(/>Примеры</g).length, 2);
assert.match(digestHtml, /<summary>.*?Mattermost.*?in-template-status.*?Настроен.*?<\/summary>/);
for (const label of ['Шаблон сообщения', 'Тема письма']) {
  assert.ok(digestHtml.includes(label + '</label><a class="aui-button"'), label);
}
assert.match(digestHtml, /Первый текст/);
assert.match(digestHtml, /Второй текст/);
assert.match(digestHtml, /Тема сводки/);
assert.doesNotMatch(digestHtml, /Скрытый текст|Telegram/);

const originalProjects = data.PAGE_DATA.projects;
data.PAGE_DATA.projects = [{ value: 'DEV', serviceDesk: false }, { value: 'HELP', serviceDesk: true }];
const renderLinks = projects => renderToStaticMarkup(React.createElement(load('admin/recipients/RecipientLinks').default, {
  projects,
  rule: { recipients: 'reporter,assignee,customfield_2', portalRecipients: ['reporter', 'customfield_2'] },
}));
const links = renderLinks(['DEV', 'HELP']);
assert.match(links, /Обычные проекты .*DEV/);
assert.match(links, /Проекты JSM .*HELP/);
assert.match(links, /Портал определяется автоматически/);
assert.doesNotMatch(renderLinks(['DEV']), /<select|портале JSM/);
assert.doesNotMatch(renderLinks(['HELP']), /Обычные проекты/);
data.PAGE_DATA.projects = originalProjects;
assert.match(links, /Команда поддержки · ID 2/);
assert.equal(links.match(/<select/g).length, 3);
assert.equal(links.match(/<option selected="" value="portal"/g)?.length || links.match(/<option value="portal" selected=""/g)?.length, 2);
assert.match(links, /один раз со ссылкой на портал/);

// Общий переключатель может скрыть исходное действие. Его шаблоны нужны для наследования в JSM даже при
// выключенной рассылке.
const email = key => ({ channel: 'EMAIL', templateKey: key, templateKeyNoText: key + '.short',
  subjectKey: key + '.subject', subjectDefault: 'Тема' });
actions[1].channels = [email('base')];
actions.push({ key: 'internalComment', title: 'Внутренний', jsmComment: true, mention: false,
  channels: [email('own')], placeholders: [] });
const context = contexts[0];
context.separateJsm = true;
context.actions.internalComment = { enabled: true, inheritTemplates: true };
context.templates = { own: 'Собственный', 'own.short': 'Краткий', base: 'Общий', 'base.subject': 'Общая тема' };
const settings = { 'email.enabled': 'true', 'delivery.requiredChannel': 'EMAIL' };
const { templateErrors } = load('admin/settingsPayload');
assert.deepEqual(Object.keys(templateErrors(settings, context)), ['base.short']);
context.templates['base.short'] = 'Общий краткий';
assert.deepEqual(Object.keys(templateErrors(settings, context)), []);
const inherited = render(settings);
assert.match(inherited, /Общая тема/);
assert.match(inherited, /Общий краткий/);
assert.doesNotMatch(inherited, /Собственный/);
assert.equal(inherited.match(/>Примеры</g).length, 2);
context.actions.internalComment.inheritTemplates = false;
assert.match(render(settings), /Собственный/);
assert.doesNotMatch(render(settings), /Общая тема/);

const RuleEditor = load('admin/digests/RuleEditor').default;
actions.find(a => a.key === 'monthlySummary').channels = catalog;
const editor = rule => renderToStaticMarkup(React.createElement(RuleEditor, { rule, selected: [], values: {} }));
assert.match(editor({ ...daily, commentHours: undefined }), /value="24"/);
assert.match(editor({ ...daily, commentHours: 37 }), /value="37"/);
assert.match(editor({ ...daily, commentHours: 0 }), /положительное целое число часов/);
assert.doesNotMatch(editor(monthly), /Период проверки/);

const { requiredLimit } = load('admin/channels/digestChannels');
const channelOnly = { ...daily, personal: false, channelsEnabled: true, statuses: { A: ['1'], B: ['2'], C: [] } };
assert.equal(requiredLimit([{ digests: [channelOnly] }], { A: ['a', 'b', 'c'], B: ['b', 'd', 'e', 'f'], C: ['g'] }), 6);
assert.match(editor(channelOnly), /Шаблон сообщения в каналы/);
assert.match(editor(channelOnly), /Изменить карту каналов/);
assert.doesNotMatch(editor(daily), /Шаблон сообщения в каналы/);

const channelHelp = editor(channelOnly);
assert.match(channelHelp, /aria-haspopup="dialog">Примеры/);
assert.match(channelHelp, /<dialog[^>]+Примеры сообщений в каналы Mattermost[^>]*>.*С названием рассылки.*С собственным заголовком.*<\/dialog>/s);
assert.doesNotMatch(channelHelp, /Вставить в пустое поле/);
assert.match(editor({ ...channelOnly, channelTemplate: '' }), /Вставить в пустое поле/);

const mixedConditions = { ...daily, inactive: true, inactiveHours: 12, staleStatus: true, statusHours: 48, unassigned: true };
assert.match(editor(mixedConditions), /несовместимы/);
assert.match(editor(mixedConditions), /Без обновлений.*value="12".*Без смены статуса.*value="48"/s);
assert.match(editor(mixedConditions), /Без срока исполнения/);
assert.match(editor({ ...mixedConditions, matchAny: true }), /ИЛИ — хотя бы одно/);
assert.equal(data.conditionError({ ...mixedConditions, matchAny: true }), '');
assert.match(data.conditionError({ statusHours: 0 }), /целое число/);
assert.match(data.conditionError({ inactiveHours: 1.5 }), /целое число/);
assert.doesNotMatch(editor(daily), /Учитывать условия/);
assert.match(editor({ ...monthly, inactive: true, inactiveHours: 0 }),
  /Без обновлений.*положительное целое число часов.*Без смены статуса/s);
