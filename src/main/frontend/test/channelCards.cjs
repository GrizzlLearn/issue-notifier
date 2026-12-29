const assert = require('node:assert/strict');
const { test } = require('node:test');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const components = require('./helpers/loadFrontend.cjs')()('admin/channels/ChannelsTab');

function render(checks = {}) {
  return renderToStaticMarkup(React.createElement(components.default, {
    values: { 'email.enabled': 'true', 'telegram.botToken.isSet': 'true' },
    checks,
  }));
}

test('channel cards start collapsed and distinguish enabled from tested', () => {
  const html = render();
  assert.equal(html.match(/<button[^>]*class="in-channel-expand"[^>]*aria-expanded="false"/g).length, 3);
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

test('digest map uses project search and displays each mapped project once', () => {
  const html = renderToStaticMarkup(React.createElement(components.default, {
    values: { 'digest.channelMap': JSON.stringify({ OPS: ['ops-team'] }) },
    checks: {},
  }));
  assert.match(html, /for="digest-project">Добавить проект/);
  assert.match(html, /id="digest-project"[^>]+role="combobox"/);
  assert.equal(html.match(/OPS/g).length, 1);
  assert.match(html, /ops-team/);
});
