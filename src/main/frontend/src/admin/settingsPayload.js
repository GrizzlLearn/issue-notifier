import { baseTemplateAction, visibleActions } from './adminData';

// Проверяем шаблоны до отправки: сервер отвечает 400 с именем ключа вроде
// action.closed.template.mattermost, а поле при этом может быть на другой вкладке.
export function templateErrors(values, context) {
  const templates = context.templates || {};
  const errors = {};
  visibleActions(values, context).forEach(action => {
    const base = context.actions?.[action.key]?.inheritTemplates && baseTemplateAction(action);
    const source = base || action;
    (source.channels || []).forEach(ch => {
      if (ch.channel === values['delivery.requiredChannel']
          && context.actions?.[action.key]?.enabled) {
        const label = (base ? action.title + " → " + base.title : action.title) + ' · ' + ch.channel;
        if (!(templates[ch.templateKey] || '').trim()) errors[ch.templateKey] = label + ' — заполните основной шаблон';
        if (ch.templateKeyNoText && !(templates[ch.templateKeyNoText] || '').trim()) {
          errors[ch.templateKeyNoText] = label + ' — заполните шаблон без текста комментария';
        }
      }
      [ch.templateKey, ch.templateKeyNoText, ch.subjectKey].filter(Boolean).forEach(key => {
        // Поддерживаем обе записи свойства пользователя, например {author.email}
        // и {author}.{email}. В каталоге допустимых переменных им соответствует один ключ.
        const unknown = [...new Set([...(templates[key] || '').matchAll(
          /\{(author|assignee|reporter|recipient)}\.?\{(displayName|email|username)}|\{(\w+(?:\.\w+)?)}/g
        )].map(m => m[1] ? m[1] + '.' + m[2] : m[3]))]
          .filter(name => !source.placeholders.includes(name));
        if (unknown.length) {
          errors[key] = 'Неизвестные плейсхолдеры: ' + unknown.map(n => '{' + n + '}').join(', ');
        }
      });
    });
  });
  return errors;
}

// Перед отправкой убираем read-only .isSet ключи и пустые секреты
// (пустое значение секрета означает «не менять», см. AdminSettingsResource).
export function buildPayload(values, saved) {
  const changes = Object.fromEntries(
    Object.entries(values).filter(([key, val]) => {
      if (key.endsWith('.isSet')) return false;
      // При первой установке выключенный режим ещё не записан в БД.
      // Сохранение списка само по себе не должно открыть доступ.
      if (key === 'access.disabled' && values['access.userKeys'] !== saved['access.userKeys']) return true;
      if ((key + '.isSet') in values && !val) return false;
      // ключ, которого админ не касался, не отправляем: иначе параллельная
      // правка другого администратора затиралась бы этим снимком
      return saved[key] !== val;
    })
  );
  // Проверяем всю группу даже при правке одного поля в старой вкладке.
  const access = ['access.disabled', 'access.all', 'access.userKeys'];
  if (access.some(key => key in changes)) {
    access.forEach(key => { changes['expected.' + key] = saved[key]; });
  }
  return changes;
}
