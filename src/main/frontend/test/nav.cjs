// Воспроизводим загрузку диалога по нажатию на пункт меню. Проверяем, как обработчик завершает
// попытку, если загрузчик и таймер отвечают в разное время.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const fs = require('node:fs');
const vm = require('node:vm');

for (const reason of ['timeout', 'reject', 'throw']) {
  test('WRM retries after ' + reason + ' and ignores stale callbacks', () => {
    let calls = 0, opened = 0, warnings = 0, timeout, click;
    const callbacks = [];
    const window = {
      alert: () => warnings++,
      WRM: { require(key, callback) {
        callbacks.push(callback);
        if (++calls === 1) {
          if (reason === 'throw') throw Error('unavailable');
          if (reason === 'reject') return { then: (_, fail) => fail() };
        }
      } },
    };
    const document = {
      getElementById: () => ({ setAttribute() {} }),
      addEventListener: (_, listener) => {
        click = () => listener({ preventDefault() {}, target: { closest: () => true } });
      },
    };
    vm.runInNewContext(fs.readFileSync(require.resolve('../src/user/nav.js'), 'utf8'), {
      __PLUGIN_KEY__: 'test', document, window, clearTimeout() {}, setTimeout(cb) { timeout = cb; },
    });
    click();
    if (reason === 'timeout') timeout();
    assert.equal(warnings, 1);
    click();
    click();
    assert.equal(calls, 2);
    window.ISSUE_NOTIFIER_OPEN = () => opened++;
    callbacks[0]();
    callbacks[1]();
    assert.equal(opened, 1);
  });
}
