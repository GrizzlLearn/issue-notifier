// Сравниваем исходные и итоговые шаблоны по действиям и каналам. Применение выбранных замен не должно
// менять исключённые строки.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const action = key => ({ key, title: key, channels: [
  { channel: 'EMAIL', templateKey: key, subjectKey: key + '.subject', templateKeyNoText: key + '.short' },
  { channel: 'TELEGRAM', templateKey: key + '.tg' },
] });
const actions = [action('mention'), { ...action('internalMention'), jsmComment: true, mention: true },
  action('dailyReminder')];
const load = require('./helpers/loadFrontend.cjs')({ ISSUE_NOTIFIER_DATA: { actions, projects: [] } });
const { copyPlan, applyCopy, templateActions, compareText } = load('admin/templates/templateCopy');
const inherited = { internalMention: { inheritTemplates: true, recipients: 'assignee' } };
const source = { id: 'a', actions: inherited, templates: { mention: '<b>{author}</b>',
  'mention.subject': 'Тема', 'mention.short': '  ', 'mention.tg': 'Чат', internalMention: 'Скрытый' } };
const target = { id: 'b', actions: inherited, templates: { mention: 'Старый',
  'mention.subject': 'Тема', 'mention.short': 'Краткий', internalMention: 'Свой' } };
const channels = ['EMAIL', 'TELEGRAM'];

test('Итоги по каналам и режимам, защита от копирования в себя', () => {
  const plan = copyPlan(source, target, templateActions, channels, false);
  assert.equal(plan.rows.length, 1);
  assert.equal(plan.rows[0].key, 'mention.tg');
  assert.equal(plan.protected, 1);
  assert.equal(plan.same, 1);
  assert.equal(plan.empty, 1);
  assert.equal(plan.inherited, 4);
  assert.equal(copyPlan(source, source, templateActions, channels, true).rows.length, 0);
  assert.equal(copyPlan(source, target, templateActions, [], true).rows.length, 0);
  assert.equal(copyPlan(source, target, [], channels, true).rows.length, 0);
  assert.equal(copyPlan(source, target, templateActions, ['EMAIL'], false).rows.length, 0);
});

test('Выборочное применение не затрагивает остальные поля, источник и настройки JSM', () => {
  const contexts = [source, target];
  const { rows } = copyPlan(source, target, templateActions, channels, true);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].linked[0], 'internalMention');
  assert.equal(applyCopy(contexts, target, []), contexts);
  const updated = applyCopy(contexts, target, [rows[0]]);
  assert.equal(updated[0], source);
  assert.equal(updated[1].actions, inherited);
  assert.deepEqual({ ...updated[1].templates }, { ...target.templates, mention: source.templates.mention });
  assert.equal(target.templates.mention, 'Старый');
  const own = copyPlan(source, { ...target, actions: {} }, [actions[1]], ['EMAIL'], true);
  assert.equal(own.rows.find(r => r.key === 'internalMention').after, source.templates.mention);
});

test('Сравнение сохраняет HTML, пробелы, переменные и длинные строки', () => {
  for (const before of ['', 'Привет {author}\n<b>текст</b>', 'слово '.repeat(5000)]) {
    const after = 'Привет {recipient}\n<b>текст</b>';
    const [left, right] = compareText(before, after);
    assert.equal(left.map(p => p.text).join(''), before);
    assert.equal(right.map(p => p.text).join(''), after);
    assert.ok(right.some(p => p.changed));
  }
});

test('Одна кнопка для всех контекстов, недоступна с одним контекстом', () => {
  const Copy = load('admin/templates/CopyTemplates').default;
  const render = contexts => renderToStaticMarkup(React.createElement(Copy, { contexts }));
  assert.match(render([source]), /disabled/);
  assert.equal(render([source, target]).match(/Копировать шаблоны/g).length, 1);
  assert.doesNotMatch(render([source, target]), /disabled/);
});

test('При открытии отмечен только действующий обязательный канал из черновика', () => {
  const { CopyForm } = load('admin/templates/CopyTemplates');
  /**
   * @param required обязательный канал
   * @param enabled значение настройки доступности канала
   * @returns подписи отмеченных каналов
   */
  function checked(required, enabled = 'true') {
    const values = { 'delivery.requiredChannel': required, 'email.enabled': 'true', 'telegram.enabled': enabled };
    const html = renderToStaticMarkup(React.createElement(CopyForm, { contexts: [source, target], values }));
    return [...html.matchAll(/<input type="checkbox"[^>]*checked=""[^>]*> ([^<]+)/g)].map(m => m[1]);
  }
  assert.deepEqual(checked('EMAIL'), ['Email']);
  assert.deepEqual(checked('TELEGRAM'), ['Telegram']);
  assert.deepEqual(checked('TELEGRAM', 'false'), []);
  assert.deepEqual(checked(''), []);
});
