// Отображаем настоящий README средствами вкладки. Проверяем, что ссылки ведут к существующим
// разделам, а HTML из примеров остаётся текстом.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const { transformFileSync } = require('@babel/core');

const filename = require.resolve('../src/admin/AboutTab.jsx');
const { code } = transformFileSync(filename, { cwd: path.resolve(__dirname, '..') });
const api = {};
vm.runInNewContext(code, {
  exports: api,
  window: {},
  __PLUGIN_KEY__: 'test',
  fetch() { throw new Error('Запрос до монтирования вкладки'); },
  require(name) {
    if (name === 'react') return React;
    if (name === '../shared/dialogEscape') return require('./helpers/loadFrontend.cjs')()('shared/dialogEscape');
    return path.basename(name) + '?v=1234';
  },
});
const initial = renderToStaticMarkup(React.createElement(api.default));
assert.match(initial, /Загрузка документации/);
assert.doesNotMatch(initial, /<img/);
const readme = fs.readFileSync(path.resolve(__dirname, '../../../../README.md'), 'utf8');
const html = renderToStaticMarkup(React.createElement(api.Documentation, { readme }));
assert.match(html, /<h1[^>]*>Issue Notifier<\/h1>/);
assert.match(html, /<table/);
assert.match(html, /&lt;b&gt;{author}&lt;\/b&gt;/);
assert.match(html, /<dialog/);
assert.ok(html.includes('<img src="/download/resources/test:documentation/notification-flow.svg?v=1234"'));
assert.match(html, /Гарантия приёма и карантин/);
const ids = [...html.matchAll(/ id="([^"]+)"/g)].map(m => m[1]);
assert.equal(new Set(ids).size, ids.length);
for (const [, target] of html.matchAll(/href="#([^"]+)"/g)) {
  assert.ok(ids.includes(target), 'Нет раздела ' + target);
}
