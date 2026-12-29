// Проверяем карточки каналов в разных состояниях формы. Введённые параметры и результат пробной
// отправки должны относиться к одному и тому же каналу.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const components = require('./helpers/loadFrontend.cjs')()('admin/channels/ChannelsTab');

/**
 * @param checks результаты проверок каналов
 * @returns HTML карточек с указанными результатами
 */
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
  assert.equal(html.match(/Каналы Mattermost для проекта OPS<\/label>/g).length, 1);
  assert.match(html, /aria-label="Удалить канал ops-team"/);
  assert.match(html, /placeholder="Например, jira_alerts"/);
  assert.doesNotMatch(html, /<textarea/);
  assert.doesNotMatch(render(), /Введите системное имя или ID канала/);
});

test('confirmed names remain intact when adding or pasting channels', () => {
  const { addChannels } = require('./helpers/loadFrontend.cjs')()('admin/channels/ChannelNames');
  const names = Object.freeze(['jira_alerts']);
  assert.equal(addChannels(names, ' ops,team\r\nteam; jira_alerts ').next.join(','), 'jira_alerts,ops,team');
  assert.equal(addChannels(names, 'jira_alerts').next, undefined);
  assert.equal(addChannels(names, 'valid,wrong name').next, undefined);
  assert.equal(addChannels(names, ' ').next, undefined);
});

test('collapsed digest map counts shared channels once across projects', () => {
  const map = Object.fromEntries(Array.from({ length: 20 }, (_, i) => ['P' + i, ['team_' + i, 'shared']]));
  const html = renderToStaticMarkup(React.createElement(components.default, {
    values: { 'digest.channelMap': JSON.stringify(map) }, checks: {},
  }));
  assert.match(html, /<details class="in-context" id="digest-map"><summary>.*Проектов: 20.*Каналов: 21<\/span><\/summary>/);
  assert.match(render(), /Проектов: 0.*Каналов: 0/);
});
