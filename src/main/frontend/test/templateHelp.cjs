// Проверяем примеры, которые администратор может вставить в редактор. Синтаксис параметров должен
// соответствовать действию и разметке выбранного канала.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const vm = require('node:vm');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const { transformFileSync } = require('@babel/core');

const { code } = transformFileSync(require.resolve('../src/admin/templates/TemplateHelp.jsx'), {
  cwd: require('node:path').resolve(__dirname, '..'),
});
const escape = require('./helpers/loadFrontend.cjs')()('shared/dialogEscape');
const api = {};
vm.runInNewContext(code, { exports: api, require: name => name === 'react' ? React : escape });

for (const [key, extra] of Object.entries({
  externalMention: 'comment', internalMention: 'comment', externalComment: 'comment', internalComment: 'comment',
  mention: 'comment', commentAdded: 'comment', assigned: 'assignee', closed: 'status',
})) {
  const action = { key, placeholders: ['issueKey', 'issueUrl', 'summary', 'project', 'author', 'reporter', 'portalUrl', extra] };
  for (const channel of ['EMAIL', 'MATTERMOST', 'TELEGRAM']) {
    test(key + ' ' + channel + ' examples match the editable fields', () => {
      const ch = { channel, templateKey: 'main' };
      if (extra === 'comment') ch.templateKeyNoText = 'hidden';
      if (channel === 'EMAIL') Object.assign(ch, { subjectKey: 'subject', subjectDefault: 'Jira {issueKey}' });
      const blocks = api.examples(action, ch);
      const fields = Object.fromEntries(blocks.map(([field, , text]) => [field, text]));
      assert.equal(fields.subject, ch.subjectDefault);
      assert.ok(fields.main.includes('{' + extra + '}'));
      const url = key.startsWith('external') ? '{portalUrl}' : '{issueUrl}';
      assert.ok(fields.main.includes(channel === 'MATTERMOST'
        ? '[{issueKey}](' + url + ')' : '<a href="' + url + '">{issueKey}</a>'));
      assert.ok(fields.main.includes('Автор заявки: {reporter}'));
      if (key === 'assigned') assert.ok(fields.main.includes('Кто назначил: {author}'));
      if (extra === 'comment') {
        assert.ok(!fields.hidden.includes('{comment}'));
        for (const text of [fields.main, fields.hidden]) {
          assert.ok(text.includes('Автор комментария: {author}'));
          assert.ok(text.includes('Автор заявки: {reporter}'));
        }
      }
      for (const text of Object.values(fields)) {
        for (const [, name] of text.matchAll(/\{(\w+)}/g)) assert.ok(action.placeholders.includes(name));
      }
      const render = props => renderToStaticMarkup(React.createElement(api.TemplateGuide, { action, ch, ...props }));
      assert.doesNotMatch(render({}), /Вставить в пустое поле|<a href=/);
      const editable = render({ values: { main: 'existing' }, setValue() {} });
      assert.equal((editable.match(/Вставить в пустое поле/g) || []).length, blocks.length - 1);
    });
  }
}

test('Escape closes only the examples dialog and consumes the shortcut', () => {
  const component = {};
  const react = { ...React, useRef: () => ({ current: null }), useState: () => [false, () => {}] };
  vm.runInNewContext(code, {
    exports: component, require: name => name === 'react' ? react : escape, URL,
    window: { location: { href: 'https://jira.example.org/admin' } },
  });
  const tree = component.default({ ch: { templateKey: 'main' } });
  const dialog = React.Children.toArray(tree.props.children).find(child => child.type === 'dialog');
  const calls = [];
  const event = {
    key: 'Enter', nativeEvent: {},
    currentTarget: { close: () => calls.push('close') },
    preventDefault: () => calls.push('prevent'),
    stopPropagation: () => calls.push('stop'),
  };
  dialog.props.onKeyDown(event);
  dialog.props.onKeyDown({ ...event, key: 'Escape', nativeEvent: { isComposing: true } });
  assert.deepEqual(calls, []);
  dialog.props.onKeyDown({ ...event, key: 'Escape' });
  assert.deepEqual(calls, ['prevent', 'stop', 'close']);
});
