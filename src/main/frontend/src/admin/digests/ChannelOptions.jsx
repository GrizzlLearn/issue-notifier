import React from 'react';
import ChannelNames from '../channels/ChannelNames';
import { MAP } from '../channels/digestChannels';

export default function ChannelOptions({ rule, patch, selected, values, editMap }) {
  const map = JSON.parse(values[MAP] || '{}');
  return <fieldset className="in-section">
    <legend>Доставка</legend>
    <div className="in-digest-delivery">
      <label><input type="checkbox" checked={rule.personal !== false}
        onChange={e => patch({ personal: e.target.checked })} /> Личные уведомления</label>
      <label><input type="checkbox" checked={!!rule.channelsEnabled}
        onChange={e => patch({ channelsEnabled: e.target.checked })} /> Отправлять в каналы Mattermost</label>
    </div>
    {rule.channelsEnabled && <>
      {values['mattermost.enabled'] !== 'true' && <p>До включения Mattermost сообщения в каналы не поступят.</p>}
      <p>Участники канала увидят ключи, названия и ссылки на задачи без уровня безопасности. Проверьте состав канала.</p>
      <select className="select" aria-label="Источник каналов" value={rule.manualChannels ? 'manual' : 'map'}
        onChange={e => patch({ manualChannels: e.target.value === 'manual' })}>
        <option value="map">Использовать общие настройки проектов</option>
        <option value="manual">Указать каналы вручную</option>
      </select>
      {rule.manualChannels
        ? <ChannelNames label="Каналы для всех выбранных проектов" names={rule.channelNames}
            change={channelNames => patch({ channelNames })} />
        : <>
          {selected.map(key => <div key={key} className={map[key]?.length ? '' : 'in-field-error'}>
            {key} — {map[key]?.join(', ') || 'Добавьте проект в карту каналов'}
          </div>)}
          <button type="button" className="aui-button aui-button-link" onClick={editMap}>Изменить карту каналов</button>
        </>}
      <label className="in-digest-field">Шаблон сообщения в каналы
        <textarea className="textarea long-field" rows={5} value={rule.channelTemplate ?? '{list_of_tasks}'}
          onChange={e => patch({ channelTemplate: e.target.value })} />
      </label>
      <p>{'{digest}'} — название рассылки. {'{list_of_tasks}'} — обязательный список задач.</p>
      <pre>{'**{digest}**\n{list_of_tasks}'}</pre>
      <pre>{'Задачи на сегодня\n{list_of_tasks}'}</pre>
    </>}
  </fieldset>;
}
