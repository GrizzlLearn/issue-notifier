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
const tab = {};
vm.runInNewContext(compiled, { exports: tab, require: name => name === 'react' ? React : name === './TemplateHelp' ? help : data });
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
