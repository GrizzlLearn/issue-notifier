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
