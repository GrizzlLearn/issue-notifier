// Проверяем сохранение общей формы и списка контекстов. Версия должна относиться к тем данным, на
// основании которых администратор подготовил правки.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const read = file => fs.readFileSync(path.join(__dirname, '../src', file), 'utf8');

/**
 * @returns {Promise<void>} завершается после выполнения проверок
 */
async function main() {
  const requests = [];
  let status = 200;
  const api = {
    window: {},
    fetch: async (url, options) => {
      requests.push({ url, options });
      return { ok: status === 200, status, headers: { get: key => key === 'Content-Type' ? 'application/json' : '"v2"' },
        json: async () => [{ id: 'saved' }],
        text: async () => JSON.stringify({ error: 'Контексты изменены другим администратором' }) };
    },
  };
  vm.createContext(api);
  vm.runInContext(read('api.js').replace(/export /g, ''), api);
  assert.equal((await api.getContexts()).etag, '"v2"');
  const saved = await api.saveContexts([{ id: 'new' }], '"v1"', { setting: 'changed' });
  assert.match(requests[1].url, /admin\/settings\/configuration$/);
  assert.equal(JSON.parse(requests[1].options.body).settings.setting, 'changed');
  assert.equal(saved.contexts[0].id, 'saved');
  assert.equal(requests[1].options.headers['If-Match'], '"v1"');
  assert.equal(requests.length, 2, 'PUT response must not require GET');
  status = 409;
  await assert.rejects(api.saveContexts([], '"v1"'), /другим администратором/);

  const app = read('admin/AdminApp.jsx');
  const actions = [{ key: 'mention', title: 'Mention', placeholders: [],
    channels: [{ channel: 'EMAIL', templateKey: 'main', templateKeyNoText: 'short' }] }];
  const validation = require('./helpers/loadFrontend.cjs')({ ISSUE_NOTIFIER_DATA: { actions, projects: [] } })('admin/settingsPayload');
  const fresh = { 'access.disabled': 'true', 'access.all': 'false', 'access.userKeys': '' };
  const draft = { ...fresh, 'access.userKeys': 'alice' };
  assert.equal(validation.buildPayload(draft, fresh)['access.disabled'], 'true');
  assert.equal(validation.buildPayload(draft, fresh)['expected.access.userKeys'], '');
  assert.equal(validation.buildPayload(draft, fresh)['expected.access.disabled'], 'true');
  assert.deepEqual(Object.keys(validation.buildPayload(fresh, fresh)), []);
  const values = { 'delivery.requiredChannel': 'EMAIL' };
  const context = { actions: { mention: { enabled: true } } };
  const complete = { ...context, templates: { main: 'x', short: 'y' } };
  assert.deepEqual(Object.keys(validation.templateErrors(values, {})), []);
  assert.deepEqual(Object.keys(validation.templateErrors(values, complete)), []);
  assert.deepEqual(Object.keys(validation.templateErrors({ ...values, ...complete.templates }, context)), ['main', 'short']);
  const handler = app.slice(app.indexOf('  async function handleSave()'), app.indexOf('  function setValue('));
  /**
   * @param conflict имитировать ли конфликт версий настроек
   * @returns {Promise<void>} завершается после проверки сценария сохранения
   */
  async function scenario(conflict) {
    const events = [];
    const state = {
      templateMessages: [], contexts: [{ id: 'default' }], DEFAULT_CONTEXT: 'default',
      SECTIONS: [], values: { setting: 'changed' }, saved: {}, testedChannels: [],
      contextsDirty: true, contextsEtag: '"old"', payload: { setting: 'changed' },
      setSaving() {}, setSuccess() {}, setTab() {},
      setError: value => { state.error = value; },
      setContexts: value => { events.push('contexts'); state.contexts = value; },
      setSavedContexts: value => { events.push('baseline'); state.baseline = value; },
      setContextsEtag: value => { state.etag = value; },
      setValues: () => assert.fail('failed settings must retain edits'),
      setSaved: () => assert.fail('failed settings must remain dirty'),
      saveContexts: async (_, etag, settings) => {
        assert.equal(etag, '"old"');
        assert.equal(settings.setting, 'changed');
        throw new Error(conflict ? 'conflict' : 'failed');
      },
      saveAdminSettings: async () => { events.push('settings'); throw new Error('failed'); },
    };
    vm.createContext(state);
    vm.runInContext(handler, state);
    await state.handleSave();
    assert.deepEqual(events, []);
    assert.equal(state.error, conflict ? 'conflict' : 'failed');
  }
  await scenario(false);
  await scenario(true);
  console.log('contextsSave: ETag, canonical PUT response, conflict and atomic save passed');
}
main().catch(error => { console.error(error); process.exitCode = 1; });
