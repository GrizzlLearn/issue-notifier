import React from 'react';

// Каждая карточка служит подписью переключателя. Выбрать вариант можно щелчком
// по любому месту примера или стрелками внутри группы.
const COMMENT_TEXT_OPTIONS = [
  {
    id: 'with',
    hidden: false,
    title: 'С текстом комментария',
    note: 'В уведомление попадёт текст комментария — до 500 символов.',
    quote: 'Проверила на стенде: округление ломается на суммах больше 10 000. '
      + 'Посмотри, пожалуйста, до релиза.',
  },
  {
    id: 'without',
    hidden: true,
    title: 'Без текста комментария',
    note: 'Придёт только факт: комментарий добавлен, без текста.',
    quote: null,
  },
];

/**
 * Значение hidden относится к цитате в уведомлении. Обе карточки остаются видимыми,
 * чтобы пользователь мог сравнить варианты и изменить выбор.
 *
 * @param {Object} props Данные компонента.
 * @param props.hidden скрывать ли текст комментария в уведомлениях
 * @param props.onChange обработчик изменения значения
 * @returns {React.ReactNode} переключатель видимости текста комментариев
 */
export default function CommentTextChoice({ hidden, onChange }) {
  return (
    <fieldset className="in-choice">
      <legend className="in-choice-legend">Текст комментария в уведомлениях</legend>
      <div className="description">
        Образец: как именно выглядит сообщение, задаёт администратор в шаблоне.
      </div>
      <div className="in-choice-grid">
        {COMMENT_TEXT_OPTIONS.map(opt => (
          // Внутри label используем строчные элементы, как требует HTML. Вертикальную раскладку примера
          // задаём в CSS.
          <label
            key={opt.id}
            className={'in-choice-card' + (hidden === opt.hidden ? ' is-selected' : '')}
          >
            <span className="in-choice-head">
              {/*
               * Для доступного имени переключателя достаточно заголовка карточки. Иначе программа чтения
               * с экрана произнесёт весь пример при каждом переходе.
               */}
              <input
                type="radio"
                name="in-comment-text"
                checked={hidden === opt.hidden}
                onChange={() => onChange(opt.hidden)}
                aria-labelledby={`in-ct-${opt.id}-title`}
                aria-describedby={`in-ct-${opt.id}-note`}
              />
              <span id={`in-ct-${opt.id}-title`} className="in-choice-title">{opt.title}</span>
            </span>

            {/*
             * Образец повторяет подпись под ним. Скрываем повтор от программы чтения с экрана и не
             * добавляем демонстрационную ссылку в порядок обхода клавишей Tab.
             */}
            <span className="in-sample" aria-hidden="true">
              <span className="in-sample-head">
                <b>Issue Notifier</b>
                <span className="in-sample-bot">БОТ</span>
                <span className="in-sample-time">10:42</span>
              </span>
              <span className="in-sample-body">
                Анна Петрова прокомментировала задачу{' '}
                <span className="in-sample-link">PAY-142</span> «Ошибка округления в счёте»
              </span>
              {opt.quote && <span className="in-sample-quote">{opt.quote}</span>}
            </span>

            <span id={`in-ct-${opt.id}-note`} className="description">{opt.note}</span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
