import React from 'react';

/** Сохраняет пустую строку во время ввода следующего канала. */
export default function ChannelNames({ names = [], change, label }) {
  return <label className="in-digest-field">{label}
    <textarea className="textarea long-field" rows={3} value={names.join('\n')}
      placeholder="По одному системному имени или ID на строку"
      onChange={event => change(event.target.value.split('\n'))}
      onBlur={event => change([...new Set(event.target.value.split('\n').map(s => s.trim()).filter(Boolean))])} />
  </label>;
}
