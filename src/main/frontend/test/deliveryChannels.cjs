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
  const next = api.toggleDeliveryChannel(old, 'MATTERMOST');
  assert.equal(next.enabled, true);
  assert.deepEqual(Array.from(next.channels), ['MATTERMOST']);
  assert.deepEqual(next.projects, ['A']);
  assert.equal(old.enabled, false);
  assert.equal(api.toggleDeliveryChannel(next, 'MATTERMOST').channels.length, 0);
});

test('adding a channel keeps existing subscriptions', () => {
  const next = api.toggleDeliveryChannel({ enabled: true, channels: ['EMAIL'] }, 'MATTERMOST');
  assert.deepEqual(Array.from(next.channels), ['EMAIL', 'MATTERMOST']);
});
