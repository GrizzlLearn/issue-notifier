// Проверяем работу списка доступа с сохранёнными ключами. Выбранные пользователи должны оставаться
// доступными при смене поисковой выдачи.
const assert = require('node:assert/strict');
const path = require('node:path');
const vm = require('node:vm');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const { transformFileSync } = require('@babel/core');

const { code } = transformFileSync(require.resolve('../src/admin/UsersTab.jsx'), {
  cwd: path.resolve(__dirname, '..'),
});
const api = {};
const alice = { value: 'JIRAUSER1', label: 'Алиса Иванова', username: 'alice' };
const bob = { value: 'JIRAUSER2', label: 'Борис Петров', username: 'bob' };
const hooks = {
  ...React,
  useEffect() {},
  useMemo(compute) { return compute(); },
  useState(initial) {
    if (initial instanceof Map) return [new Map([[alice.value, alice], [bob.value, bob]]), () => {}];
    if (Array.isArray(initial)) return [[alice, bob]];
    return [initial];
  },
};
vm.runInNewContext(code, { exports: api, Map, require: name => name === 'react' ? hooks : {} });
const values = { 'access.all': 'false', 'access.userKeys': alice.value };
const render = () => api.default({ values, setValue(key, value) { values[key] = value; } });
const markup = () => renderToStaticMarkup(render());
const html = markup();
assert.match(html, /Выбранные пользователи \(1\)/);
assert.match(html, /Доступные пользователи \(1\)/);
assert.match(html, /Алиса Иванова<small>alice/);
assert.doesNotMatch(html, /JIRAUSER/);
assert.equal((html.match(/class="in-user-row"/g) || []).length, 2);
const columns = () => render().props.children.at(-1).props.children;
columns()[1].props.onMove(bob);
assert.equal(values['access.userKeys'], 'JIRAUSER1\nJIRAUSER2');
assert.match(markup(), /Выбранные пользователи \(2\)/);
columns()[0].props.onMove(alice);
assert.equal(values['access.userKeys'], bob.value);
values['access.all'] = 'true';
assert.doesNotMatch(markup(), /in-user-columns/);
values['access.all'] = 'false';
assert.equal(columns()[0].props.users[0].username, 'bob');

const column = columns()[1];
const largeList = Array.from({ length: 1000 }, (_, i) => ({
  value: 'key' + i, label: 'User ' + i, username: 'login' + i,
}));
const page = renderToStaticMarkup(React.cloneElement(column, { users: largeList, more: true }));
assert.match(page, /Показать ещё/);
assert.equal((page.match(/class="in-user-row"/g) || []).length, 20);
const last = renderToStaticMarkup(React.cloneElement(column, { atLimit: true }));
assert.doesNotMatch(last, /Показать ещё/);
assert.match(last, /100 совпадениями/);

/**
 * @param value ключ режима доступа
 * @returns свойства переключателя выбранного режима
 */
function mode(value) {
  return render().props.children[2].find(label => label.key === value).props.children[0].props;
}
mode('off').onChange();
assert.equal(mode('off').checked, true);
assert.doesNotMatch(markup(), /in-user-columns/);
assert.match(markup(), /Выключено для всех/);
assert.equal(values['access.userKeys'], bob.value);
mode('selected').onChange();
assert.equal(columns()[0].props.users[0].username, 'bob');
mode('all').onChange();
assert.equal(values['access.disabled'], 'false');
assert.equal(mode('all').checked, true);
for (const key of Object.keys(values)) delete values[key];
assert.equal(mode('off').checked, true);

values['access.userKeys'] = 'missing-user';
assert.match(markup(), /Профиль не загружен/);
assert.match(markup(), /missing-user/);
columns()[0].props.onMove(columns()[0].props.users[0]);
assert.equal(values['access.userKeys'], '');
