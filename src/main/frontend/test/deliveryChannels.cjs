// Проверяем личный выбор при наличии обязательного канала. Изменение дополнительных каналов не должно
// отключить обязательную доставку.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const api = require('./helpers/loadFrontend.cjs')()('user/utils/deliveryChannels');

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
