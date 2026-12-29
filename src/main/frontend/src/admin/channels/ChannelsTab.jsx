import React from 'react';
import { SECTIONS } from './sections';
import DigestChannelMap from './DigestChannelMap';
import ChannelCard from './ChannelCard';
import TelegramCoverage from './TelegramCoverage';

/**
 * @param {Object} props Данные компонента.
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @param props.checks результаты проверок по каналам
 * @param props.setChecks обработчик обновления результатов проверок
 * @param props.minimum минимальный лимит каналов для действующих правил
 * @returns {React.ReactNode} вкладка настройки способов доставки
 */
export default function ChannelsTab({ values, setValue, checks, setChecks, minimum }) {
  // Список обязательных каналов зависит от ещё не сохранённых переключателей.
  // Если прежний канал выключили, показываем приглашение выбрать другой.
  const enabled = SECTIONS.filter(s => values[s.channel.toLowerCase() + '.enabled'] === 'true');
  const required = values['delivery.requiredChannel'] || '';
  return (
    <div className="in-channels">
      <div className="in-channel">
        <div className="in-channel-details">
          <label className="label" htmlFor="in-required-channel">Обязательный канал доставки</label>
          <select className="select" id="in-required-channel" disabled={!enabled.length}
                  value={enabled.some(s => s.channel === required) ? required : ''}
                  onChange={e => setValue('delivery.requiredChannel', e.target.value)}>
            <option value="" disabled>{enabled.length ? 'Выберите канал' : 'Сначала включите канал'}</option>
            {enabled.map(s => <option key={s.channel} value={s.channel}>{s.title}</option>)}
          </select>
          <p className="description">Пользователи с доступом к плагину не смогут отключить этот канал.
            Остальные каналы они выбирают сами.</p>
          {required === 'TELEGRAM' && values['access.disabled'] !== 'true' && <TelegramCoverage all={values['access.all']} keys={values['access.userKeys']} />}
        </div>
      </div>
      {SECTIONS.map(section => (
        <ChannelCard key={section.channel} section={section} values={values} setValue={setValue}
                     check={checks[section.channel]} setChecks={setChecks} />
      ))}
      <DigestChannelMap values={values} setValue={setValue} minimum={minimum} />
    </div>
  );
}
