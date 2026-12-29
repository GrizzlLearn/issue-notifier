// Проверяем связь истории с выбранной рассылкой. При просмотре подробностей важно сохранить
// идентификаторы правила и запуска, даже если их названия совпадают.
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

test('preview renders untrusted task fields as text and displays exclusions', () => {
  const Preview = load('admin/digests/PreviewMessages').default;
  const data = { total: 2, selected: 1, recipients: 0, channels: 1, warnings: [], excluded: [{ key: 'ABC-2', reason: 'Статус' }],
    messages: [{ target: 'mm-channel:xyz', label: 'jira_alerts', channel: 'MATTERMOST',
      text: '<b>ABC-1</b>', limit: 16000, count: 1 }] };
  const html = renderToStaticMarkup(React.createElement(Preview, { data }));
  assert.match(html, /&lt;b&gt;ABC-1&lt;\/b&gt;/);
  assert.match(html, /ABC-2 — Статус/);
  assert.match(html, /Каналов Mattermost 1/);
});

test('unsaved draft can be previewed but not launched', () => {
  const Actions = load('admin/digests/DigestActions').default;
  const html = renderToStaticMarkup(React.createElement(Actions, { dirty: true, rule: { enabled: true, id: 'a' } }));
  assert.match(html, /disabled="">Запустить сейчас/);
  assert.match(html, /class="aui-button">Предпросмотр/);
});
