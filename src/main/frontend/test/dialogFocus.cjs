// Проверяем порядок работы клавиатуры при открытом диалоге. Нажатие Escape во вложенном элементе не
// должно закрыть сразу несколько уровней интерфейса.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const fs = require('node:fs');
const vm = require('node:vm');

test('Tab wraps inside the visible panel and skips disabled and inert controls', () => {
  const source = fs.readFileSync(require.resolve('../src/user/UserSettingsModal.jsx'), 'utf8');
  const document = {};
  const control = (options = {}) => ({
    tabIndex: 0, getClientRects: () => [{}],
    matches: () => options.disabled, closest: () => options.inert,
    visibility: options.hidden ? 'hidden' : 'visible',
    focus() { document.activeElement = this; },
  });
  const first = control(), last = control(), dialog = control();
  dialog.querySelectorAll = () => [
    control({ hidden: true }), first, last, control({ disabled: true }), control({ inert: true }),
  ];
  const ctx = { document, dialogRef: { current: dialog }, getComputedStyle: el => el };
  const start = source.indexOf('function handleDialogKeyDown(');
  vm.runInNewContext(source.slice(start, source.indexOf('\n  }', start) + 4), ctx);
  /**
   * @param from элемент с исходным фокусом
   * @param shiftKey нажата ли клавиша Shift
   * @param expected ожидаемый элемент после перехода
   */
  function tab(from, shiftKey, expected) {
    from.focus();
    let prevented = false;
    ctx.handleDialogKeyDown({ key: 'Tab', shiftKey, preventDefault() { prevented = true; } });
    assert.ok(prevented);
    assert.equal(document.activeElement, expected);
  }
  tab(dialog, true, last);
  tab(dialog, false, first);
  tab(last, false, first);
  tab(first, true, last);
  dialog.querySelectorAll = () => [];
  tab(dialog, true, dialog);
});

test('Escape в личных настройках закрывает окно только после закрытия подсказок Jira', () => {
  const { handleDialogEscape } = require('./helpers/loadFrontend.cjs')()('shared/dialogEscape');
  const source = fs.readFileSync(require.resolve('../src/user/UserSettingsModal.jsx'), 'utf8');
  const calls = [];
  const ctx = { handleDialogEscape, handleClose: () => calls.push('close') };
  const start = source.indexOf('function handleDialogKeyDown(');
  vm.runInNewContext(source.slice(start, source.indexOf('\n  }', start) + 4), ctx);
  let expanded = true;
  const event = {
    key: 'Escape',
    target: { closest: () => ({ matches: () => false, querySelector: () => expanded }) },
    preventDefault: () => calls.push('prevent'),
    stopPropagation: () => calls.push('stop'),
  };
  ctx.handleDialogKeyDown(event);
  expanded = false;
  ctx.handleDialogKeyDown({ ...event, defaultPrevented: true });
  ctx.handleDialogKeyDown({ ...event, nativeEvent: { isComposing: true } });
  assert.deepEqual(calls, []);
  ctx.handleDialogKeyDown(event);
  assert.deepEqual(calls, ['prevent', 'stop', 'close']);
  ctx.handleDialogKeyDown({ ...event, repeat: true });
  assert.equal(calls.filter(call => call === 'close').length, 1);
});
