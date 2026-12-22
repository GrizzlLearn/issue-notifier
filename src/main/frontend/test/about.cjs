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
  require(name) {
    if (name === 'react') return React;
    return fs.readFileSync(path.resolve(path.dirname(filename), name), 'utf8');
  },
});
const html = renderToStaticMarkup(React.createElement(api.default));
assert.match(html, /<h1[^>]*>Issue Notifier<\/h1>/);
assert.match(html, /<table/);
assert.match(html, /&lt;b&gt;{author}&lt;\/b&gt;/);
assert.match(html, /<dialog/);
assert.match(html, /<img src="&lt;svg/);
assert.match(html, /Гарантия приёма и карантин/);
const ids = [...html.matchAll(/ id="([^"]+)"/g)].map(m => m[1]);
assert.equal(new Set(ids).size, ids.length);
for (const [, target] of html.matchAll(/href="#([^"]+)"/g)) {
  assert.ok(ids.includes(target), 'Нет раздела ' + target);
}
