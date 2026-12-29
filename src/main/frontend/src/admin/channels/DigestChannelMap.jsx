import React from 'react';
import { PAGE_DATA, PROJECT_LABELS } from '../adminData';
import ItemPicker from '../contexts/ItemPicker';
import ChannelNames from './ChannelNames';
import { LIMIT, MAP } from './digestChannels';

export default function DigestChannelMap({ values, setValue, minimum }) {
  const map = JSON.parse(values[MAP] || '{}');
  const update = next => setValue(MAP, JSON.stringify(next));
  return <fieldset className="in-section" id="digest-map">
    <legend>Каналы Mattermost для рассылок</legend>
    <div className="field-group">
      <label className="label" htmlFor="digest-channel-limit">Лимит каналов на одну рассылку</label>
      <input id="digest-channel-limit" type="number" className="text short-field" min="1" value={values[LIMIT] ?? '5'}
        onChange={e => setValue(LIMIT, e.target.value)} />
      <p className="description">Если каналов больше, при сохранении лимит увеличится до нужного значения. Сейчас требуется {minimum}.</p>
    </div>
    <div className="field-group">
      <label className="label" htmlFor="digest-project">Добавить проект</label>
      <div style={{ maxWidth: 500 }}>
        <ItemPicker id="digest-project" items={PAGE_DATA.projects} selected={Object.keys(map)}
          onAdd={key => update({ ...map, [key]: [] })}
          placeholder="Начните вводить ключ или название проекта"
          chosenText="Проект уже добавлен в карту." />
      </div>
      <p className="description">Введите по одному системному имени или ID на строку. Добавьте бота в каждый канал.</p>
    </div>
    {Object.entries(map).map(([key, names]) => <div key={key} className="field-group">
      <ChannelNames label={PROJECT_LABELS[key] || key} names={names} change={list => update({ ...map, [key]: list })} />
      <button type="button" className="aui-button aui-button-link" onClick={() => {
        const next = { ...map };
        delete next[key];
        update(next);
      }}>Удалить проект из карты</button>
    </div>)}
  </fieldset>;
}
