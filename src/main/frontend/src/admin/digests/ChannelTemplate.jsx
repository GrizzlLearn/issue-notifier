import React, { useRef } from 'react';
import { Example } from '../templates/TemplateHelp';
import { closeNativeDialog } from '../../shared/dialogEscape';

const examples = [
  ['Без списка задач', 'Проверьте задачи, которые требуют внимания.'],
  ['С названием рассылки', '**{digest}**\n{list_of_tasks}'],
  ['С собственным заголовком', 'Задачи на сегодня\n{list_of_tasks}'],
];

/**
 * Текст публикации редактируется отдельно от личной сводки. Пример можно вставить в черновик, не
 * меняя шаблоны, которые получат отдельные сотрудники.
 *
 * @param {Object} props Данные компонента.
 * @param props.value текущее значение поля
 * @param props.onChange обработчик изменения значения
 * @returns {React.ReactNode} редактор шаблона сообщения для общего канала
 */
export default function ChannelTemplate({ value, onChange }) {
  const dialog = useRef(null);
  return <>
    <div className="in-example-row in-template-label">
      <label className="label" htmlFor="digest-channel-template">Шаблон сообщения в каналы</label>
      <button type="button" className="aui-button aui-button-link" aria-haspopup="dialog"
        onClick={() => dialog.current.showModal()}>Примеры</button>
    </div>
    <textarea id="digest-channel-template" className="textarea long-field" rows={5}
      value={value} onChange={e => onChange(e.target.value)} />
    <p className="description">Можно написать обычный текст. Сообщение уйдёт, только если найдутся подходящие задачи.</p>
    <dialog className="in-template-dialog" ref={dialog} onKeyDown={closeNativeDialog}
      aria-label="Примеры сообщений в каналы Mattermost">
      <div className="in-template-guide">
        <h2>Примеры сообщений в каналы Mattermost</h2>
        <dl>
          <dt><code>{'{digest}'}</code></dt><dd>Название рассылки</dd>
          <dt><code>{'{list_of_tasks}'}</code></dt><dd>Каждая задача с новой строки по шаблону из раздела «Формат задач».</dd>
        </dl>
        {examples.map(([title, text]) => <Example key={title} title={title} text={text}
          insert={value.trim() ? undefined : () => { onChange(text); dialog.current.close(); }} />)}
      </div>
      <div className="in-example-row">
        <button type="button" className="aui-button" onClick={() => dialog.current.close()}>Закрыть</button>
      </div>
    </dialog>
  </>;
}
