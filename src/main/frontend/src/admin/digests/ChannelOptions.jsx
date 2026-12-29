import React from 'react';
import ChannelTemplate from './ChannelTemplate';
import ChannelNames from '../channels/ChannelNames';
import { MAP } from '../channels/digestChannels';

/**
 * Правило может использовать общую карту проектов или собственный список. Выбор режима определяет
 * источник адресов для этой рассылки и не меняет карту других правил.
 *
 * @param {Object} props Данные компонента.
 * @param props.rule параметры правила рассылки
 * @param props.patch обработчик изменения отдельных полей правила
 * @param props.selected выбранные элементы
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.editMap обработчик перехода к привязке каналов к проектам
 * @returns {React.ReactNode} параметры отправки рассылки в общие каналы
 */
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
      <p>Если включить список задач, все участники канала увидят все поля из шаблона строки для задач без уровня безопасности. Проверьте состав канала.</p>
      <select className="select" aria-label="Источник каналов" value={rule.manualChannels ? 'manual' : 'map'}
        onChange={e => patch({ manualChannels: e.target.value === 'manual' })}>
        <option value="map">Использовать общие настройки проектов</option>
        <option value="manual">Указать каналы вручную</option>
      </select>
      {rule.manualChannels
        ? <ChannelNames id="digest-manual-channels" label="Каналы Mattermost для всех выбранных проектов" names={rule.channelNames}
            change={channelNames => patch({ channelNames })} />
        : <>
          {selected.map(key => <div key={key} className={map[key]?.length ? '' : 'in-field-error'}>
            {key} — {map[key]?.join(', ') || 'Добавьте проект в карту каналов'}
          </div>)}
          <button type="button" className="aui-button aui-button-link" onClick={editMap}>Изменить карту каналов</button>
        </>}
      <ChannelTemplate value={rule.channelTemplate ?? '{list_of_tasks}'} onChange={channelTemplate => patch({ channelTemplate })} />
    </>}
  </fieldset>;
}
