import { closeNativeDialog } from '../../shared/dialogEscape';
import React, { useRef, useState } from 'react';
import { DEFAULT_CONTEXT } from '../adminData';
import { applyCopy, compareText, copyPlan, templateActions } from './templateCopy';

const names = { EMAIL: 'Email', MATTERMOST: 'Mattermost', TELEGRAM: 'Telegram' };
const channels = [...new Set(templateActions.flatMap(a => a.channels?.map(ch => ch.channel) || []))];
/**
 * @param list текущий список выбранных ключей
 * @param key ключ элемента
 * @returns список с добавленным ключом или без него, если он уже был выбран
 */
const toggle = (list, key) => list.includes(key) ? list.filter(k => k !== key) : [...list, key];

/**
 * @param {Object} props Данные компонента.
 * @param props.row предлагаемые изменения одного поля шаблона
 * @param props.checked выбрана ли строка для копирования
 * @param props.onChange обработчик изменения значения
 * @returns {React.ReactNode} сравнение старого и нового текста поля
 */
function Preview({ row, checked, onChange }) {
  const [left, right] = React.useMemo(() => compareText(row.before, row.after), [row.before, row.after]);
  /**
   * @param parts фрагменты текста с отметками отличий
   * @param Tag элемент разметки изменённых фрагментов
   * @returns текст с выделенными изменениями
   */
  function render(parts, Tag) {
    return parts.map((part, i) => part.changed ? <Tag key={i}>{part.text}</Tag> : part.text);
  }
  return (
    <section className="in-copy-row">
      <label><input type="checkbox" checked={checked} onChange={onChange} />{' '}
        <strong>{row.title} · {names[row.channel]} · {row.label}</strong>
      </label>
      {row.linked.length > 0 && <div>Также используют этот шаблон: {row.linked.join(', ')}</div>}
      <div className="in-copy-pair">
        <div><b>Было</b><div>{row.before.trim() ? render(left, 'del') : <em>Не заполнено</em>}</div></div>
        <div><b>Стало</b><div>{render(right, 'ins')}</div></div>
      </div>
    </section>
  );
}

/**
 * Сначала сравниваем тексты выбранных контекстов. Администратор может исключить отдельные замены до
 * применения, поэтому выбор строк храним отдельно от исходных шаблонов.
 *
 * @param {Object} props Данные компонента.
 * @param props.contexts контексты проектов в текущей конфигурации
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.apply обработчик применения выбранных изменений
 * @param props.close обработчик закрытия диалога
 * @returns {React.ReactNode} форма выбора контекстов и полей для копирования
 */
export function CopyForm({ contexts, values, apply, close }) {
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [all, setAll] = useState(true);
  const [actions, setActions] = useState([]);
  const [selected, setSelected] = useState(() => channels.filter(ch =>
    ch === values['delivery.requiredChannel'] && values[ch.toLowerCase() + '.enabled'] === 'true'));
  const [overwrite, setOverwrite] = useState(false);
  const [excluded, setExcluded] = useState([]);
  const source = contexts.find(c => c.id === from);
  const target = contexts.find(c => c.id === to);
  const plan = copyPlan(source, target, all ? templateActions : actions, selected, overwrite);
  const rows = plan.rows.filter(row => !excluded.includes(row.key));
  const replaced = rows.filter(row => row.before.trim()).length;

  /**
   * @param c контекст для отображения в списке
   * @returns название контекста с учётом варианта для остальных проектов
   */
  function contextName(c) {
    return c.id === DEFAULT_CONTEXT ? 'Остальные проекты' : c.name?.trim() || `Контекст без названия №${contexts.indexOf(c) + 1}`;
  }

  /**
   * @param label подпись списка
   * @param value ключ выбранного контекста
   * @param setValue обработчик выбора
   * @param omit контекст, исключённый из списка
   * @returns поле выбора контекста
   */
  function contextPicker(label, value, setValue, omit) {
    return <label>{label}
      <select className="select" value={value} onChange={e => {
        setValue(e.target.value);
        setExcluded([]);
        setOverwrite(false);
      }}>
        <option value="">Выберите контекст</option>
        {contexts.map(c => c.id !== omit && <option key={c.id} value={c.id}>
          {contextName(c)}
        </option>)}
      </select>
    </label>;
  }
  return <>
    <h2 id="in-copy-title">Копирование шаблонов</h2>
    <div className="in-copy-pair">
      {contextPicker('Из контекста', from, setFrom, to)}
      {contextPicker('В контекст', to, setTo, from)}
    </div>
    <fieldset><legend>Действия</legend>
      <label><input type="radio" name="copy-actions" checked={all} onChange={() => setAll(true)} /> Все действия</label>
      <label><input type="radio" name="copy-actions" checked={!all} onChange={() => setAll(false)} /> Выбрать действия</label>
      {!all && <div>{templateActions.map(a => <label key={a.key}>
        <input type="checkbox" checked={actions.includes(a)} onChange={() => setActions(toggle(actions, a))} /> {a.title}
      </label>)}</div>}
    </fieldset>
    <fieldset><legend>Каналы, включая отключённые</legend>
      {channels.map(ch => <label key={ch}>
        <input type="checkbox" checked={selected.includes(ch)} onChange={() => setSelected(toggle(selected, ch))} /> {names[ch]}
      </label>)}
    </fieldset>
    <fieldset><legend>Режим копирования</legend>
      <label><input type="radio" name="copy-mode" checked={!overwrite} onChange={() => setOverwrite(false)} /> Только пустые поля</label>
      <label><input type="radio" name="copy-mode" checked={overwrite} onChange={() => setOverwrite(true)} /> Перезаписать заполненные</label>
    </fieldset>
    {source && target && <>
      <p role="status">Будет заполнено: {rows.length - replaced} · <strong className={replaced ? 'in-copy-warning' : ''}>
        Будет перезаписано: {replaced}</strong><br />
        Пропущено заполненных: {plan.protected} · Пустых у источника: {plan.empty} · Совпадений: {plan.same}
      </p>
      {plan.inherited > 0 && <p>Пропущено полей с наследованием JSM: {plan.inherited}. Их текст задаётся в базовом действии.</p>}
      {plan.rows.length ? <h3>Предварительный просмотр изменений</h3> : <p>Нет изменений для копирования.</p>}
      {plan.rows.map(row => <Preview key={row.key} row={row} checked={!excluded.includes(row.key)}
        onChange={() => setExcluded(toggle(excluded, row.key))} />)}
    </>}
    <div className="in-copy-footer">
      <span>{source && target && <><strong>{contextName(source)} → {contextName(target)}</strong><br /></>}
        Выбрано {rows.length} из {plan.rows.length}. Изменения попадут в черновик.</span>
      <button type="button" className="aui-button" onClick={close}>Отмена</button>
      <button type="button" className="aui-button aui-button-primary" disabled={!rows.length}
        onClick={() => apply(target, rows)}>Копировать ({rows.length})</button>
    </div>
  </>;
}

/**
 * @param {Object} props Данные компонента.
 * @param props.contexts контексты проектов в текущей конфигурации
 * @param props.setContexts обработчик обновления списка контекстов
 * @param props.values значения полей формы с учётом несохранённых правок
 * @returns {React.ReactNode} элементы управления копированием шаблонов
 */
export default function CopyTemplates({ contexts, setContexts, values }) {
  const dialog = useRef(null);
  const [open, setOpen] = useState(false);
  const [message, setMessage] = useState('');
  React.useEffect(() => {
    if (open) dialog.current.showModal();
  }, [open]);
  function close() { dialog.current.close(); }
  /**
   * @param target контекст назначения
   * @param rows отмеченные изменения шаблонов
   */
  function apply(target, rows) {
    setContexts(applyCopy(contexts, target, rows));
    setMessage(`Скопировано полей: ${rows.length}. Сохраните настройки для применения изменений.`);
    close();
  }
  return <div style={{ marginBottom: 12 }}>
    <button type="button" className="aui-button" disabled={contexts.length < 2} aria-haspopup="dialog"
      onClick={() => { setMessage(''); setOpen(true); }}>Копировать шаблоны</button>
    <span role="status"> {contexts.length < 2 ? 'Для копирования нужны два контекста.' : message}</span>
    <dialog ref={dialog} onKeyDown={closeNativeDialog} className="in-template-dialog in-copy" aria-labelledby="in-copy-title" onClose={() => setOpen(false)}>
      {open && <CopyForm values={values} contexts={contexts} apply={apply} close={close} />}
    </dialog>
  </div>;
}
