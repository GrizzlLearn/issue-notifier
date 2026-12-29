import React from 'react';
import { PAGE_DATA, PROJECT_LABELS } from '../adminData';
import ItemPicker from '../contexts/ItemPicker';
import ChannelNames from './ChannelNames';
import { LIMIT, MAP } from './digestChannels';

/**
 * Общая форма хранит карту проектов одной строкой JSON. При изменении проекта обновляем карту
 * целиком, чтобы сохранить привязки остальных проектов.
 *
 * @param {Object} props Данные компонента.
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @param props.minimum минимальный лимит каналов для действующих правил
 * @returns {React.ReactNode} редактор привязок каналов к проектам
 */
export default function DigestChannelMap({ values, setValue, minimum }) {
  const map = JSON.parse(values[MAP] || '{}');
  const update = next => setValue(MAP, JSON.stringify(next));
  const projects = Object.keys(map);
  const channels = new Set(Object.values(map).flat());
  return <details className="in-context" id="digest-map">
    <summary>
      <span className="in-context-title">Каналы Mattermost для рассылок</span>
      <span className="in-context-state">Проектов: {projects.length}</span>
      <span className="in-context-state">Каналов: {channels.size}</span>
    </summary>
    <div className="in-context-body in-digest-map">
      <div className="field-group">
        <label className="label" htmlFor="digest-channel-limit">Лимит каналов на одну рассылку</label>
        <input id="digest-channel-limit" type="number" className="text short-field" min="1" value={values[LIMIT] ?? '5'}
          onChange={e => setValue(LIMIT, e.target.value)} />
        <p className="description">Если каналов больше, при сохранении лимит увеличится до нужного значения. Сейчас требуется {minimum}.</p>
      </div>
      <div className="field-group">
        <label className="label" htmlFor="digest-project">Добавить проект</label>
        <div style={{ maxWidth: 500 }}>
          <ItemPicker id="digest-project" items={PAGE_DATA.projects} selected={projects}
            onAdd={key => update({ ...map, [key]: [] })}
            placeholder="Начните вводить ключ или название проекта"
            chosenText="Проект уже добавлен в карту." />
        </div>
      </div>
      {Object.entries(map).map(([key, names]) => <div key={key} className="field-group">
        <ChannelNames id={`digest-channels-${key}`} label={`Каналы Mattermost для проекта ${PROJECT_LABELS[key] || key}`} names={names} change={list => update({ ...map, [key]: list })} />
        <button type="button" className="aui-button aui-button-link" onClick={() => {
          const next = { ...map };
          delete next[key];
          update(next);
        }}>Удалить проект из карты</button>
      </div>)}
    </div>
  </details>;
}
