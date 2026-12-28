import React, { useState } from 'react';
import { newContext } from './newContext';
import { PAGE_DATA, DEFAULT_CONTEXT, PROJECT_LABELS, hintStyle } from '../adminData';
import ContextCard from './ContextCard';

// Все карточки работают с одним списком. Изменение состава одной группы может повлиять на остальные.
export default function ContextsTab({ contexts, setContexts }) {
  const [sourceId, setSourceId] = useState('');
  const source = contexts.find(c => c.id === sourceId);

  // Порядок карточек может меняться. По идентификатору находим именно тот контекст, из которого пришла правка.
  function update(id, next) {
    setContexts(contexts.map(c => (c.id === id ? next : c)));
  }

  // Новую карточку вставляем перед «Остальными проектами», чтобы общий раздел оставался последним.
  function add() {
    // До сохранения используем временный идентификатор для правок и ключа React. Постоянный выдаст сервер.
    setContexts([...contexts.filter(c => c.id !== DEFAULT_CONTEXT),
      newContext(source),
      ...contexts.filter(c => c.id === DEFAULT_CONTEXT)]);
    setSourceId('');
  }

  // Встроенный контекст есть даже при первой установке. Подсказку показываем,
  // пока администратор не добавил свой первый контекст.
  const explicit = contexts.filter(c => c.id !== DEFAULT_CONTEXT);

  return (
    <>
      <div style={{ ...hintStyle, marginBottom: 12 }}>
        Контекст объединяет проекты с общими настройками действий. Проект и категория входят ровно в один контекст. Тексты уведомлений относятся к выбранному контексту и задаются на вкладке «Действия».
      </div>

      {explicit.length === 0 && (
        <div className="aui-message aui-message-info" style={{ marginBottom: 12 }}>
          Явных контекстов нет — все проекты настраиваются как «Остальные проекты».
        </div>
      )}

      {contexts.map(context => (
        <ContextCard
          key={context.id}
          contexts={contexts}
          context={context}
          projects={PAGE_DATA.projects}
          labels={PROJECT_LABELS}
          onChange={next => update(context.id, next)}
          onRemove={() => setContexts(contexts.filter(c => c.id !== context.id))}
        />
      ))}

      <div style={{ display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8 }}>
        <label htmlFor="in-template-source">Скопировать шаблоны из</label>
        <select id="in-template-source" className="select" value={source?.id || ''}
                onChange={event => setSourceId(event.target.value)}>
          <option value="">Не копировать</option>
          {contexts.map((item, index) => (
            <option key={item.id} value={item.id}>
              {item.id === DEFAULT_CONTEXT ? 'Остальные проекты' : item.name?.trim() || `Контекст без названия №${index + 1}`}
            </option>
          ))}
        </select>
        <button type="button" className="aui-button" onClick={add}>Добавить контекст</button>
      </div>
      {source && <p style={hintStyle}>
        Скопируются текущие тексты действий и темы писем, включая несохранённые правки.
        Копия независима. Проекты, получатели, рассылки и настройки действий останутся пустыми.
      </p>}
    </>
  );
}
