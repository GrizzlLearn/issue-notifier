import { closeNativeDialog } from '../../shared/dialogEscape';
import React, { useState, useRef } from 'react';

const names = { EMAIL: 'Email', TELEGRAM: 'Telegram', MATTERMOST: 'Mattermost' };
const descriptions = {
  list_of_tasks: 'список задач со ссылками', user: 'имя пользователя',
  issueKey: 'ключ задачи', issueUrl: 'ссылка на задачу', summary: 'тема задачи',
  portalUrl: 'ссылка на заявку на портале JSM. Если портал недоступен, используется ссылка Jira',
  project: 'проект', author: 'автор комментария или пользователь, выполнивший действие',
  reporter: 'автор заявки (Reporter)',
  'reporter.displayName': 'отображаемое имя автора заявки', 'reporter.email': 'почта автора заявки',
  'reporter.username': 'логин автора заявки',
  'author.displayName': 'отображаемое имя автора', 'author.email': 'почта автора',
  'author.username': 'логин автора', comment: 'текст комментария',
  recipient: 'получатель уведомления с учётом делегирования',
  'recipient.displayName': 'отображаемое имя получателя', 'recipient.email': 'почта получателя',
  'recipient.username': 'логин получателя',
  'assignee.displayName': 'отображаемое имя исполнителя', 'assignee.email': 'почта исполнителя',
  'assignee.username': 'логин исполнителя',
  assignee: 'исполнитель', status: 'новый статус',
};

/**
 * Каталог хранит составные поля в виде author.email. При вставке преобразуем имя в синтаксис шаблона
 * {author}.{email}.
 *
 * @param name имя параметра шаблона без фигурных скобок
 * @returns запись параметра в синтаксисе шаблона
 */
export function placeholderText(name) {
  return '{' + name.replace('.', '}.{') + '}';
}

/**
 * Каждый пример содержит ключ поля, подпись и текст. По ключу форма определяет,
 * куда вставить пример, даже если рядом есть тема и два варианта сообщения.
 *
 * @param action описание действия и его каналов
 * @param ch описание канала и поддерживаемого формата сообщения
 * @returns примеры заполнения полей для выбранного действия и канала
 */
export function examples(action, ch) {
  const markdown = ch.channel === 'MATTERMOST';
  const email = ch.channel === 'EMAIL';
  if (action.key === 'dailyReminder' || action.key === 'monthlySummary') {
    const daily = action.key === 'dailyReminder';
    const title = daily ? 'Напоминание о задачах без комментариев' : 'Ежемесячная сводка по задачам';
    const lines = [
      (daily ? '⏰ ' : '📊 ') + (markdown ? '*' + title + '*' : '<b>' + title + '</b>'),
      daily ? 'Уважаемый {recipient}! У вас есть задачи, в которых нет комментариев за последние сутки:'
        : 'Уважаемый {recipient}! Вот ваши закрытые задачи, ожидающие вашего подтверждения:',
      '', '{list_of_tasks}',
      daily ? '📌 Пожалуйста, обновите статус или добавьте комментарий по каждой задаче.'
        : '🔗 Пожалуйста, подтвердите выполнение работ или обновите статусы.',
    ];
    const result = [[ch.templateKey, 'Сообщение', lines.join(email ? '<br>' : '\n')]];
    if (ch.subjectKey) result.unshift([ch.subjectKey, 'Тема письма', title]);
    return result;
  }
  // Для внешних комментариев в примерах ведём клиента на портал. У него может
  // не быть доступа к обычной странице задачи в Jira.
  const external = ['externalMention', 'externalComment'].includes(action.key);
  const issueUrl = external ? '{portalUrl}' : '{issueUrl}';
  const link = markdown ? `[{issueKey}](${issueUrl})` : `<a href="${issueUrl}">{issueKey}</a>`;
  const titles = {
    mention: '🔔 Вас упомянули в комментарии',
    commentAdded: '💬 Новый комментарий',
    externalMention: '🔔 Вас упомянули во внешнем комментарии',
    internalMention: '🔔 Вас упомянули во внутреннем комментарии',
    externalComment: '💬 Новый внешний комментарий',
    internalComment: '💬 Новый внутренний комментарий',
    assigned: 'Вас назначили исполнителем',
    closed: 'Задача переведена в статус «{status}»',
  };
  const title = titles[action.key] || action.title;
  const lines = [
    markdown ? '**' + title + '**' : '<b>' + title + '</b>',
    '👤 Автор заявки: {reporter}',
    action.key === 'assigned' ? 'Кто назначил: {author}' : action.key === 'closed'
      ? 'Кто изменил статус: {author}' : 'Автор комментария: {author}',
    ...(action.key === 'assigned' ? ['Исполнитель: {assignee}'] : []),
    '📌 Задача: ' + link + ' — {summary}',
  ];
  const body = lines.join(email ? '<br>' : '\n');
  const comment = (email ? '<br>' : '\n') + '📝 Комментарий: {comment}';
  const blocks = [];
  if (ch.subjectKey) blocks.push([ch.subjectKey, 'Тема письма', ch.subjectDefault]);
  blocks.push([ch.templateKey, ch.templateKeyNoText ? 'С текстом комментария' : 'Сообщение',
    ch.templateKeyNoText ? body + comment : body]);
  if (ch.templateKeyNoText) blocks.push([ch.templateKeyNoText, 'Без текста комментария', body]);
  return blocks;
}

/**
 * В отдельной справке пример можно скопировать. При открытии из редактора
 * родитель также может передать обработчик вставки текста в нужное поле.
 *
 * @param {Object} props Данные компонента.
 * @param props.title заголовок раздела или примера
 * @param props.text исходный текст для обработки
 * @param props.insert обработчик вставки примера в шаблон
 * @returns {React.ReactNode} пример шаблона с кнопкой вставки
 */
export function Example({ title, text, insert }) {
  const code = useRef(null);
  const [notice, setNotice] = useState('');
  // Браузер может запретить доступ к буферу обмена. В этом случае выделяем текст, чтобы его можно было
  // скопировать вручную.
  /**
   * @returns {Promise<void>} завершается после копирования текста
   */
  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      setNotice('Скопировано');
    } catch {
      if (!code.current) return;
      const range = document.createRange();
      range.selectNodeContents(code.current);
      const selection = window.getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
      setNotice('Текст выделен. Нажмите Ctrl+C или ⌘C.');
    }
  }
  return (
    <section>
      <div className="in-example-row">
        <strong>{title}</strong>
        <button type="button" className="aui-button" onClick={copy}>Копировать</button>
        {insert && <button type="button" className="aui-button aui-button-primary"
                          onClick={insert}>Вставить в пустое поле</button>}
      </div>
      <pre ref={code}>{text}</pre>
      <span role="status">{notice}</span>
    </section>
  );
}

/**
 * Для рассылок показываем несколько вариантов одного шаблона. Для событий
 * набор примеров зависит от действия и доступных полей канала.
 *
 * @param {Object} props Данные компонента.
 * @param props.action описание действия и его каналов
 * @param props.ch описание канала и поддерживаемого формата сообщения
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @returns {React.ReactNode} справка по параметрам и примерам шаблонов
 */
export function TemplateGuide({ action, ch, values, setValue }) {
  const digest = action.key === 'monthlySummary' || action.key === 'dailyReminder';
  const blocks = digest ? [
    ...(ch.subjectKey ? [[ch.subjectKey, 'Тема письма', 'Сводка по задачам']] : []),
    [ch.templateKey, 'Краткая сводка', ['Здравствуйте, {recipient}!', '', '{list_of_tasks}'].join(ch.channel === 'EMAIL' ? '<br>' : '\n')],
    ...['dailyReminder', 'monthlySummary'].map(key => [
      ch.templateKey, key === 'dailyReminder' ? 'Напоминание исполнителям' : 'Сводка авторам',
      examples({ key }, { ...ch, subjectKey: null })[0][2],
    ]),
  ] : examples(action, ch);
  return (
    <div className="in-template-guide">
      <h2>{digest ? 'Рассылки' : action.title} · {names[ch.channel]}</h2>
      <p>{ch.channel === 'MATTERMOST' ? 'Используйте Markdown для ссылок и выделения текста.'
        : ch.channel === 'EMAIL' ? 'Тема письма — обычный текст, тело — HTML.'
          : 'Используйте HTML Telegram. Для новой строки нажмите Enter вместо тега <br>.'}</p>
      <p>Пишите имена переменных в фигурных скобках. При отправке плагин подставит данные задачи.</p>
      {blocks.map(([key, title, text]) => (
        <Example key={title} title={title} text={text}
                 insert={setValue && !values[key] ? () => setValue(key, text) : null} />
      ))}
      {ch.templateKeyNoText && <p>Если текст комментария скрыт, используется второй вариант сообщения.
        Оставьте его без <code>{'{comment}'}</code>.</p>}
      <h3>Доступные переменные</h3>
      <dl>{action.placeholders.map(name => (
        <React.Fragment key={name}>
          <dt><code>{placeholderText(name)}</code></dt><dd>{digest && name === 'recipient' ? 'имя получателя рассылки' : descriptions[name] || name}</dd>
        </React.Fragment>
      ))}</dl>
      <p>{digest ? 'Включите {list_of_tasks} в текст сообщения. В теме письма список задач недоступен.' : 'Если тело сообщения пустое, отправки не будет.'}</p>
    </div>
  );
}

/**
 * Один и тот же пример доступен в диалоге и по прямой ссылке. В ссылку
 * включаем только ключ шаблона, без текущего содержимого формы.
 *
 * @param props действие, канал, значения формы и обработчик изменения шаблона
 * @returns {React.ReactNode} элементы управления показом справки
 */
export default function TemplateHelp(props) {
  const dialog = useRef(null);
  const [visible, setVisible] = useState(false);
  const url = new URL(window.location.href);
  url.hash = '';
  url.search = '';
  url.searchParams.set('templateHelp', props.ch.templateKey);
  // Обычный клик открывает диалог. Для открытия в новой вкладке и браузеров
  // без showModal сохраняем стандартное поведение ссылки.
  /**
   * @param e событие перехода по ссылке на справку
   */
  function open(e) {
    if (e.button !== 0 || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey || !dialog.current?.showModal) return;
    e.preventDefault();
    setVisible(true);
    dialog.current.showModal();
  }
  return (
    <>
      <a className="aui-button" href={url.href} target="_blank" rel="noopener noreferrer" onClick={open}
         aria-haspopup="dialog">Примеры</a>
      <dialog className="in-template-dialog" ref={dialog} onKeyDown={closeNativeDialog}
              onClose={() => setVisible(false)} aria-label="Примеры шаблонов">
        {visible && <TemplateGuide {...props} />}
        <div className="in-example-row">
          <a href={url.href} target="_blank" rel="noopener noreferrer">Открыть в новой вкладке</a>
          <button type="button" className="aui-button" onClick={() => dialog.current.close()}>Закрыть</button>
        </div>
      </dialog>
    </>
  );
}
