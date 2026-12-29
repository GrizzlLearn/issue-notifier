import React from 'react';
import { hintStyle } from '../adminData';

/**
 * Пустое поле при сохранении оставляет прежний токен. Для замены достаточно ввести новое значение без
 * загрузки старого секрета в браузер.
 *
 * @param {Object} props Данные компонента.
 * @param props.field описание поля с секретным значением
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @returns {React.ReactNode} поле замены секрета без показа сохранённого значения
 */
export default function SecretField({ field, values, setValue }) {
  // Индикатор отражает состояние на сервере. Введённый взамен токен пока
  // существует только в форме и может быть отменён.
  const isSet = values[field.isSetKey] === 'true';
  const typed = values[field.key] || '';

  return (
    <>
      <label className="label" htmlFor={field.key}>
        {field.label}
        <span style={{ ...hintStyle, marginLeft: 8, fontWeight: 'normal', color: isSet ? '#14892c' : '#707070' }}>
          {isSet ? '● Установлен' : '○ Не задан'}
        </span>
      </label>
      <input
        id={field.key}
        className="text"
        type="password"
        value={typed}
        placeholder={isSet ? 'Оставьте пустым, чтобы не менять' : field.placeholder}
        onChange={e => setValue(field.key, e.target.value)}
        style={{ width: '100%' }}
        autoComplete="new-password"
      />
      {isSet && typed && (
        <div style={hintStyle}>Новое значение заменит сохранённый токен после сохранения.</div>
      )}
    </>
  );
}
