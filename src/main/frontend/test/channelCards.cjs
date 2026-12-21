const assert = require('node:assert/strict');
const { test } = require('node:test');
const vm = require('node:vm');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const { transformFileSync } = require('@babel/core');

const { code } = transformFileSync(require.resolve('../src/admin/ChannelsTab.jsx'), { cwd: require('node:path').resolve(__dirname, '..') });
const components = {};
vm.runInNewContext(code, {
  exports: components,
  require: name => name === 'react' ? React : {},
});

function render(checks = {}) {
  return renderToStaticMarkup(React.createElement(components.default, {
    values: { 'email.enabled': 'true', 'telegram.botToken.isSet': 'true' },
    checks,
  }));
}

test('channel cards start collapsed and distinguish enabled from tested', () => {
  const html = render();
  assert.equal(html.match(/aria-expanded="false"/g).length, 3);
  assert.equal(html.match(/aria-checked="true"/g).length, 1);
  assert.equal(html.match(/В этом сеансе не проверялся/g).length, 3);
  assert.match(html, /Оставьте пустым, чтобы не менять/);
  assert.equal(html.match(/На адрес почты/g).length, 2);
  assert.doesNotMatch(html.split('id="in-details-TELEGRAM"')[1], /На адрес почты/);
});

test('each channel shows its own test status and escapes server messages', () => {
  const html = render({
    EMAIL: { ok: true, time: '10:01' },
    MATTERMOST: { ok: false, time: '10:02', message: '<failure>' },
    TELEGRAM: { pending: true },
  });
  assert.match(html, /Проверка пройдена · 10:01/);
  assert.match(html, /Ошибка проверки · 10:02/);
  assert.match(html, /&lt;failure&gt;/);
  assert.match(html, /Отправка…/);
});
