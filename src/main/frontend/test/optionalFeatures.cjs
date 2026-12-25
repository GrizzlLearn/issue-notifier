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
}).code, { exports: help, require });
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
assert.equal(monthly.portal, true);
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
