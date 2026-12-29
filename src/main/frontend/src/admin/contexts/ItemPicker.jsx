import React, { useState, useEffect, useRef } from 'react';
import { hintStyle } from '../adminData';

const MAX_SUGGESTIONS = 20;

// В справочнике могут быть сотни проектов и категорий. По мере ввода показываем
// короткий список совпадений, а выбранные значения оставляем видимыми отдельно.
// У каждого поля свой id, чтобы aria-controls связывал его с нужным списком подсказок.
// Если родитель сам выводит выбранные элементы и управляет удалением, onRemove не нужен.
export default function ItemPicker({ id, items, selected, labels, onAdd, onRemove, placeholder, chosenText }) {
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  // После Escape сохраняем введённый текст. Отдельный флаг не даёт подсказкам
  // сразу открыться снова по тому же запросу.
  const [closed, setClosed] = useState(false);
  const listRef = useRef(null);

  // активный пункт держим в зоне видимости только при переборе стрелками —
  // в ref-колбэке это срабатывало на каждый рендер и дёргало список при вводе
  useEffect(() => {
    listRef.current?.children[active]?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  const text = query.trim().toLowerCase();
  const suggestions = text && !closed
    ? items
        .filter(p => !selected.includes(p.value)
          && (p.value.toLowerCase().includes(text) || p.label.toLowerCase().includes(text)))
        .slice(0, MAX_SUGGESTIONS)
    : [];

  // После изменения запроса прежний индекс может выйти за границы новой выдачи.
  // Начинаем с первой подсказки и снова разрешаем показ списка.
  function changeQuery(value) {
    setQuery(value);
    setActive(0);
    setClosed(false);
  }

  // Родителю нужен стабильный ключ. Текст поиска очищаем, чтобы сразу можно было добавить ещё один пункт.
  function pick(item) {
    onAdd(item.value);
    setQuery('');
    setActive(0);
  }

  // Escape можно нажать и при пустой выдаче. Для выбора стрелками или Enter нужен хотя бы один вариант.
  function handleKeyDown(e) {
    if (e.key === 'Escape') {
      setClosed(true);
      return;
    }
    if (suggestions.length === 0) {
      return;
    }
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setActive(prev => Math.min(prev + 1, suggestions.length - 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setActive(prev => Math.max(prev - 1, 0));
    } else if (e.key === 'Enter') {
      e.preventDefault();
      pick(suggestions[active]);
    }
  }

  return (
    <div style={{ position: 'relative' }}>
      {onRemove && selected.length > 0 && (
        <div style={{ marginBottom: 6 }}>
          {selected.map(key => (
            <span key={key} className="aui-label" style={{ marginRight: 6, display: 'inline-block' }}>
              {labels[key] || key}
              <button
                type="button"
                className="in-chip-remove"
                onClick={() => onRemove(key)}
                aria-label={'Убрать ' + (labels[key] || key)}
              >×</button>
            </span>
          ))}
        </div>
      )}

      <input
        id={id}
        className="text"
        type="text"
        value={query}
        onChange={e => changeQuery(e.target.value)}
        onKeyDown={handleKeyDown}
        placeholder={placeholder}
        style={{ width: '100%' }}
        role="combobox"
        aria-expanded={suggestions.length > 0}
        aria-autocomplete="list"
        // список есть в DOM только когда есть подсказки, иначе ссылка висела бы в пустоту
        aria-controls={suggestions.length > 0 ? `${id}-suggestions` : undefined}
        aria-activedescendant={suggestions.length > 0 ? `${id}-option-${active}` : undefined}
      />

      {suggestions.length > 0 && (
        <ul className="in-suggestions" id={`${id}-suggestions`} role="listbox" ref={listRef}>
          {suggestions.map((item, index) => (
            <li
              key={item.value}
              id={`${id}-option-${index}`}
              role="option"
              aria-selected={index === active}
              className={'in-suggestion' + (index === active ? ' is-active' : '')}
              onMouseEnter={() => setActive(index)}
              onClick={() => pick(item)}
            >
              {item.label}
              {item.serviceDesk && <span style={{ ...hintStyle, marginLeft: 6 }}>Service Desk</span>}
            </li>
          ))}
        </ul>
      )}

      {text && suggestions.length === 0 && !closed && (
        <div style={{ ...hintStyle, marginTop: 4 }}>
          {items.some(p => selected.includes(p.value)
            && (p.value.toLowerCase().includes(text) || p.label.toLowerCase().includes(text)))
            ? chosenText
            : 'Ничего не найдено.'}
        </div>
      )}
    </div>
  );
}
