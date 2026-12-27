import React from 'react';
import { PAGE_DATA, DEFAULT_CONTEXT, PROJECT_LABELS, hintStyle } from '../adminData';
import ContextCard from './ContextCard';

// Все карточки работают с одним списком. Изменение состава одной группы может повлиять на остальные.
export default function ContextsTab({ contexts, setContexts }) {
  // Порядок карточек может меняться. По идентификатору находим именно тот контекст, из которого пришла правка.
  function update(id, next) {
    setContexts(contexts.map(c => (c.id === id ? next : c)));
  }

  // Новую карточку вставляем перед «Остальными проектами», чтобы общий раздел оставался последним.
  function add() {
    // До сохранения используем временный идентификатор для правок и ключа React. Постоянный выдаст сервер.
    setContexts([...contexts.filter(c => c.id !== DEFAULT_CONTEXT),
      { id: `new-${Date.now()}`, name: '', projects: [], categories: [], actions: {}, templates: {}, closedStatuses: {} },
      ...contexts.filter(c => c.id === DEFAULT_CONTEXT)]);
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

      <button type="button" className="aui-button" onClick={add}>Добавить контекст</button>
    </>
  );
}
