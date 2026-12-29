const assert = require('node:assert/strict');
const { test } = require('node:test');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const load = require('./helpers/loadFrontend.cjs')();
const { DeliveryList } = load('admin/digests/DigestDetails');
const DigestIssueCheck = load('admin/digests/DigestIssueCheck').default;

test('only unresolved addressable failures offer retry', () => {
  const rows = [
    { recipient: 'user<&', channel: 'EMAIL', status: 'SENT', count: 3 },
    { recipient: 'mm-channel:abc', channel: 'MATTERMOST', status: 'ERROR', failureId: 7, count: 2 },
    { recipient: 'mm-name:missing', channel: 'MATTERMOST', status: 'ERROR', failureId: 0, count: 1 },
    { recipient: 'user', channel: 'TELEGRAM', status: 'RECOVERED', failureId: 0 },
  ];
  const render = busy => renderToStaticMarkup(React.createElement(DeliveryList, { rows, busy }));
  assert.match(render(), /Пользователь user&lt;&amp; · Email/);
  assert.match(render(), /Канал abc · Mattermost/);
  assert.equal(render().match(/Повторить/g).length, 1);
  assert.match(render(), /Ошибка устранена повторной отправкой/);
  assert.match(render(7), /disabled=""[^>]*>Отправка…/);
});

test('issue lookup requires a key and identifies the selected run', () => {
  const html = renderToStaticMarkup(React.createElement(DigestIssueCheck, { ruleId: 'rule', runId: 17 }));
  assert.match(html, /for="digest-key-17"/);
  assert.match(html, /disabled=""[^>]*>Проверить/);
});
