const assert = require('node:assert/strict');
const { test } = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../src/user/UserSettingsModal.jsx'), 'utf8');
const api = {};
vm.runInNewContext(source.slice(source.indexOf('function activeChannels('), source.indexOf('function SettingsTab(')), api);

test('disabled profile only enables the channel explicitly selected', () => {
  const old = { enabled: false, channels: ['EMAIL', 'MATTERMOST'], projects: ['A'] };
  assert.equal(api.activeChannels(old).length, 0);
  const next = api.toggleDeliveryChannel(old, 'EMAIL');
  assert.equal(next.enabled, true);
  assert.deepEqual(Array.from(next.channels), ['EMAIL']);
  assert.deepEqual(next.projects, ['A']);
  assert.equal(old.enabled, false);
  assert.equal(api.toggleDeliveryChannel(next, 'EMAIL').channels.length, 0);
});

test('removing the last optional channel keeps Mattermost selected', () => {
  const settings = { enabled: true, requiredChannel: 'MATTERMOST', channels: ['MATTERMOST', 'EMAIL'] };
  const next = api.toggleDeliveryChannel(settings, 'EMAIL');
  assert.deepEqual(Array.from(next.channels), ['MATTERMOST']);
  assert.equal(api.toggleDeliveryChannel(next, 'MATTERMOST'), next);
});

test('the admin can require any channel and the others remain optional', () => {
  const channels = ['MATTERMOST', 'EMAIL', 'TELEGRAM'];
  for (const requiredChannel of channels) {
    const settings = { enabled: true, requiredChannel, channels };
    assert.equal(api.toggleDeliveryChannel(settings, requiredChannel), settings);
    for (const other of channels.filter(ch => ch !== requiredChannel)) {
      const next = api.toggleDeliveryChannel(settings, other);
      assert.ok(next.channels.includes(requiredChannel));
      assert.ok(!next.channels.includes(other));
    }
  }
});
