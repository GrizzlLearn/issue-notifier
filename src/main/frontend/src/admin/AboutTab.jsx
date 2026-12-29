import { closeNativeDialog } from '../shared/dialogEscape';
import React, { useEffect, useRef, useState } from 'react';
import readmeFile from '../../../../../README.md';
import diagramFile from '../../../../../notification-flow.svg';

const base = (window.AJS ? AJS.contextPath() : '') + '/download/resources/' + __PLUGIN_KEY__ + ':documentation/';
const diagram = base + diagramFile;
let cachedReadme;

/**
 * @param title заголовок раздела или примера
 * @returns идентификатор раздела для внутренних ссылок
 */
const anchor = title => 'in-doc-' + title.toLowerCase().replace(/[^\p{L}\p{N}\s-]/gu, '').replace(/\s+/g, '-');

/**
 * Разбираем только разметку, которую использует справка. HTML в примерах шаблонов должен остаться
 * видимым текстом.
 *
 * @param text исходный текст для обработки
 * @param openDiagram обработчик открытия схемы в отдельном окне
 * @returns фрагменты строки с разметкой и ссылками
 */
function inline(text, openDiagram) {
  const tokens = /\x60([^\x60]+)\x60|\*\*(.+?)\*\*|(!?)\[([^\]]+)]\(([^)]+)\)/g;
  const parts = [];
  let pos = 0;
  for (const match of text.matchAll(tokens)) {
    const [raw, code, bold, image, label, href] = match;
    const key = match.index;
    parts.push(text.slice(pos, key));
    if (code) parts.push(<code key={key}>{code}</code>);
    else if (bold) parts.push(<strong key={key}>{inline(bold, openDiagram)}</strong>);
    else if (href === 'notification-flow.svg') {
      parts.push(image ? <img key={key} src={diagram} alt={label} /> :
        <button key={key} type="button" className="aui-button aui-button-link" onClick={openDiagram}>{label}</button>);
    } else if (href.startsWith('#')) {
      parts.push(<a key={key} href={'#' + anchor(href.slice(1))}>{label}</a>);
    } else if (/^https?:\/\//i.test(href)) {
      parts.push(<a key={key} href={href}>{label}</a>);
    } else parts.push(raw);
    pos = key + raw.length;
  }
  parts.push(text.slice(pos));
  return parts;
}

/**
 * Читаем README по строкам. Для таблиц и списков сразу забираем весь блок,
 * чтобы следующая итерация начиналась с первого ещё не разобранного абзаца.
 *
 * @param readme содержимое README в формате Markdown
 * @param openDiagram обработчик открытия схемы в отдельном окне
 * @returns блоки документа в порядке чтения
 */
function documentBlocks(readme, openDiagram) {
  const lines = readme.split(/\r?\n/);
  const blocks = [];
  // Строим оглавление и содержимое за один проход, чтобы ссылки вели к тем же
  // заголовкам, которые пользователь видит в тексте.
  const sections = [];
  const format = text => inline(text, openDiagram);
  let i = 0;
  while (i < lines.length) {
    const key = i;
    const line = lines[i++];
    if (!line.trim()) continue;
    const heading = /^(#{1,6}) (.+)/.exec(line);
    if (line.startsWith('~~~') || line.startsWith('\x60\x60\x60')) {
      const start = i;
      while (i < lines.length && !lines[i].startsWith(line.slice(0, 3))) i++;
      blocks.push(<pre key={key}><code>{lines.slice(start, i++).join('\n')}</code></pre>);
    } else if (heading) {
      const title = heading[2];
      const Tag = 'h' + heading[1].length;
      if (Tag === 'h2') sections.push(title);
      blocks.push(<Tag key={key} id={anchor(title)}>{format(title)}</Tag>);
    } else if (line.startsWith('|') && /^\|\s*:?-+/.test(lines[i] || '')) {
      const cells = row => row.trim().slice(1, -1).split('|').map(cell => format(cell.trim()));
      i++;
      const rows = [];
      while (lines[i]?.startsWith('|')) {
        rows.push(<tr key={i}>{cells(lines[i++]).map((cell, n) => <td key={n}>{cell}</td>)}</tr>);
      }
      blocks.push(<div key={key} className="in-doc-table"><table className="aui">
        <thead><tr>{cells(line).map((cell, n) => <th key={n}>{cell}</th>)}</tr></thead>
        <tbody>{rows}</tbody>
      </table></div>);
    } else if (/^(-|\d+\.) /.test(line)) {
      const ordered = !line.startsWith('-');
      const marker = ordered ? /^\d+\. / : /^- /;
      const List = ordered ? 'ol' : 'ul';
      const items = [];
      for (let n = key; n < lines.length && marker.test(lines[n]); n++) {
        items.push(<li key={n}>{format(lines[n].replace(marker, ''))}</li>);
        i = n + 1;
      }
      blocks.push(<List key={key} start={ordered ? parseInt(line, 10) : undefined}>{items}</List>);
    } else blocks.push(<p key={key}>{format(line)}</p>);
  }
  return { sections, blocks };
}

/**
 * Ссылки оглавления используют идентификаторы разделов текущего документа. Для схемы открываем
 * увеличенное изображение в диалоге, чтобы сохранить позицию чтения.
 *
 * @param {Object} props Данные компонента.
 * @param props.readme содержимое README в формате Markdown
 * @returns {React.ReactNode} содержимое README с навигацией
 */
export function Documentation({ readme }) {
  const dialog = useRef(null);
  const { sections, blocks } = documentBlocks(readme, () => dialog.current.showModal());
  return (
    <div className="in-doc">
      <nav aria-label="Содержание">
        <h3>Содержание</h3>
        {sections.map(title => <a key={title} href={'#' + anchor(title)}>{title}</a>)}
      </nav>
      <article>{blocks}</article>
      <dialog ref={dialog} onKeyDown={closeNativeDialog} aria-label="Схема работы плагина">
        <button type="button" className="aui-button" onClick={() => dialog.current.close()}>Закрыть</button>
        <img src={diagram} alt="Схема работы плагина" />
      </dialog>
    </div>
  );
}

/**
 * При повторном открытии используем уже загруженный текст. Кеш живёт только до перезагрузки страницы
 * Jira.
 *
 * @returns {React.ReactNode} вкладка с документацией плагина
 */
export default function AboutTab() {
  const [readme, setReadme] = useState(cachedReadme);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (readme || failed) return undefined;
    const controller = new AbortController();
    /**
     * @returns {Promise<void>} завершается после загрузки данных для отображения
     */
    async function load() {
      // После истечения сессии Jira может вернуть страницу входа с кодом 200.
      // Не сохраняем её в кеше документации.
      const response = await fetch(base + readmeFile, { signal: controller.signal });
      if (!response.ok || response.headers.get('content-type')?.includes('text/html')) {
        throw new Error('README unavailable');
      }
      const text = await response.text();
      if (!text.trim()) throw new Error('Empty README');
      if (controller.signal.aborted) return;
      cachedReadme = text;
      setReadme(text);
    }
    load().catch(() => { if (!controller.signal.aborted) setFailed(true); });
    return () => controller.abort();
  }, [readme, failed]);

  if (failed) return (
    <div className="aui-message aui-message-error" role="alert">
      Не удалось загрузить документацию.{' '}
      <button type="button" className="aui-button" onClick={() => setFailed(false)}>Повторить</button>
    </div>
  );
  if (!readme) return <div role="status">Загрузка документации…</div>;
  return <Documentation readme={readme} />;
}
