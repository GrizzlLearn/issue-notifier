const assert = require('node:assert/strict');
const { test } = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../src/user/UserSettingsModal.jsx'), 'utf8');
const api = {};
vm.runInNewContext(source.slice(source.indexOf('function activeChannels('), source.indexOf('function SettingsTab(')), api);

test('removing the last optional channel keeps Mattermost selected', () => {
  const settings = { requiredChannel: 'MATTERMOST', channels: ['MATTERMOST', 'EMAIL'] };
  const next = api.toggleDeliveryChannel(settings, 'EMAIL');
  assert.deepEqual(Array.from(next.channels), ['MATTERMOST']);
  assert.equal(api.toggleDeliveryChannel(next, 'MATTERMOST'), next);
});

test('the admin can require any channel and the others remain optional', () => {
  const channels = ['MATTERMOST', 'EMAIL', 'TELEGRAM'];
  for (const requiredChannel of channels) {
    const settings = { requiredChannel, channels };
    assert.equal(api.toggleDeliveryChannel(settings, requiredChannel), settings);
    for (const other of channels.filter(ch => ch !== requiredChannel)) {
      const next = api.toggleDeliveryChannel(settings, other);
      assert.ok(next.channels.includes(requiredChannel));
      assert.ok(!next.channels.includes(other));
    }
  }
});

test('pausing additional channels preserves subscriptions and required Telegram', () => {
  const settings = { enabled: false, requiredChannel: 'TELEGRAM', channels: ['TELEGRAM', 'EMAIL'] };
  assert.deepEqual(Array.from(api.activeChannels(settings)), ['TELEGRAM']);
  assert.equal(api.toggleDeliveryChannel(settings, 'EMAIL'), settings);
  assert.deepEqual(api.activeChannels({ ...settings, enabled: true }), settings.channels);
});
