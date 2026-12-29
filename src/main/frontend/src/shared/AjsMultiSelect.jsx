import React, { useEffect, useRef } from 'react';

const HTML_ESCAPES = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };

/**
 * @param s значение для вставки в HTML
 * @returns текст с экранированными специальными символами HTML
 */
const escapeHtml = s => String(s ?? '').replace(/[&<>"']/g, ch => HTML_ESCAPES[ch]);

/**
 * Подключает AJS.MultiSelect к форме React. Виджет Jira создаёт поле поиска и управляет выбранными
 * элементами. При событии change читаем значения исходного select через jQuery и передаём их форме.
 *
 * @param {Object} props Данные компонента.
 * @param props.id идентификатор элемента
 * @param props.initialItems элементы, выбранные при открытии формы
 * @param props.url адрес поиска вариантов в Jira
 * @param props.onChange обработчик изменения значения
 * @param props.ariaLabel доступное имя поля для программы чтения с экрана
 * @returns {React.ReactNode} поле множественного выбора Jira с поиском
 */
export default function AjsMultiSelect({ id, initialItems, url, onChange, ariaLabel }) {
  const selectRef = useRef(null);
  // Обработчик Jira регистрируется один раз. Через ref он видит актуальную
  // функцию родителя без пересоздания виджета и потери ввода.
  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;

  useEffect(() => {
    // Jira загружает модуль асинхронно. Если диалог успели закрыть, поздний ответ
    // не должен создавать виджет для уже удалённого элемента.
    let cancelled = false;

    window.require(
      ['jira/ajs/select/multi-select', 'jira/ajs/list/group-descriptor', 'jira/ajs/list/item-descriptor', 'jquery'],
      (MultiSelect, GroupDescriptor, ItemDescriptor, jQuery) => {
        if (cancelled || !selectRef.current) return;

        // После каждого изменения читаем весь выбор из исходного списка. Так одинаково
        // обрабатываются добавление, удаление отдельного значения и очистка поля.
        function handleChange() {
          const keys = Array.from(selectRef.current.options)
            .filter(o => o.selected)
            .map(o => o.value);
          onChangeRef.current(keys);
        }

        jQuery(selectRef.current).on('change', handleChange);

        const widget = new MultiSelect({
          element: jQuery(selectRef.current),
          itemAttrDisplayed: 'label',
          showDropdownButton: false,
          removeOnUnSelect: true,
          ajaxOptions: {
            url,
            minQueryLength: 1,
            // Справочники плагина возвращают ключ и подпись в формате виджета. Дополнительный запрос к
            // стандартному REST API Jira не требуется.
            data: query => ({ query }),
            formatResponse(items) {
              const group = new GroupDescriptor({ weight: 0 });
              (items || []).forEach(item => {
                // Виджет вставляет результат как HTML. Экранируем название проекта и имя пользователя,
                // чтобы символы в данных не превратились в разметку.
                group.addItem(new ItemDescriptor({
                  value: item.value,
                  label: item.label,
                  html: escapeHtml(item.label),
                }));
              });
              return [group];
            },
          },
        });

        // Виджет скрывает исходный select. Назначаем доступное имя созданному полю ввода, на которое
        // фактически переходит фокус.
        if (ariaLabel) {
          const field = widget.$field
            || jQuery(selectRef.current).closest('.jira-multi-select').find('input').first();
          field?.attr?.('aria-label', ariaLabel);
        }
      }
    );

    return () => { cancelled = true; };
    // Виджет читает initialItems и url только при создании. Для полной замены исходного выбора родитель
    // должен заново создать компонент.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <select
      ref={selectRef}
      id={id}
      multiple
      defaultValue={initialItems.map(item => item.value)}
      style={{ display: 'none' }}
    >
      {initialItems.map(item => (
        <option key={item.value} value={item.value}>{item.label}</option>
      ))}
    </select>
  );
}
