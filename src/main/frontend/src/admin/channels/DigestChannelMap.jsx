import React from 'react';
import { PAGE_DATA, PROJECT_LABELS } from '../adminData';
import ChannelNames from './ChannelNames';
import { LIMIT, MAP } from './digestChannels';

export default function DigestChannelMap({ values, setValue, minimum }) {
  const map = JSON.parse(values[MAP] || '{}');
  const update = next => setValue(MAP, JSON.stringify(next));
  return <fieldset className="in-section" id="digest-map">
    <legend>Каналы Mattermost для рассылок</legend>
    <label>Лимит каналов на одну рассылку
      <input type="number" className="text short-field" min="1" value={values[LIMIT] ?? '5'}
        onChange={e => setValue(LIMIT, e.target.value)} />
    </label>
    <p>Если каналов больше, при сохранении лимит увеличится до нужного значения. Сейчас требуется {minimum}.</p>
    <label>Добавить проект
      <select className="select" value="" onChange={e => update({ ...map, [e.target.value]: [] })}>
        <option value="" disabled>Выберите проект Jira</option>
        {PAGE_DATA.projects.filter(p => !Object.hasOwn(map, p.value)).map(p =>
          <option key={p.value} value={p.value}>{p.label}</option>)}
      </select>
    </label>
    <p>Введите по одному системному имени или ID на строку. Добавьте бота в каждый канал.</p>
    {Object.entries(map).map(([key, names]) => <div key={key} style={{ marginBottom: 12 }}>
      <ChannelNames label={PROJECT_LABELS[key] || key} names={names} change={list => update({ ...map, [key]: list })} />
      <button type="button" className="aui-button aui-button-link" onClick={() => {
        const next = { ...map };
        delete next[key];
        update(next);
      }}>Удалить проект из карты</button>
    </div>)}
  </fieldset>;
}
