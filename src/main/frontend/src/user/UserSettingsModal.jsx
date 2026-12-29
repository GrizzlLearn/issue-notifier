import { handleDialogEscape } from '../shared/dialogEscape';
import React, { useState, useEffect, useRef, useCallback } from 'react';
import { getUserSettings, getDelegation, resolveProject, resolveUser } from '../api';
import { resolveItems } from './utils/resolveItems';
import WatchingTab from './tabs/WatchingTab';
import SettingsTab from './tabs/SettingsTab';
import DelegationTab from './tabs/DelegationTab';

/**
 * @param {Object} props Данные компонента.
 * @param props.onClose обработчик закрытия окна настроек
 * @returns {React.ReactNode} диалог личных настроек
 */
export default function UserSettingsModal({ onClose }) {
  const [tab, setTab] = useState('settings');
  const [settings, setSettings] = useState(null);
  const [saving, setSaving] = useState(false);
  const [delegation, setDelegation] = useState(null);
  const [projectItems, setProjectItems] = useState([]);
  const [delegateItems, setDelegateItems] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [delegationDirty, setDelegationDirty] = useState(false);
  const dialogRef = useRef(null);
  const savedSettingsRef = useRef('');

  // Заранее запрашиваем названия проектов и имена заместителей. Виджет Jira читает
  // выбранные элементы только при создании, поэтому к этому моменту нужны все подписи.
  useEffect(() => {
    const controller = new AbortController();
    Promise.all([
      getUserSettings(controller.signal),
      getDelegation(controller.signal),
    ])
      .then(async ([s, d]) => {
        const projectKeys = (s.projects || []).filter(k => k !== '*');
        const [projItems, delItems] = await Promise.all([
          resolveItems(projectKeys, resolveProject, controller.signal),
          resolveItems(d.toUserKeys || [], resolveUser, controller.signal),
        ]);
        setSettings(s);
        savedSettingsRef.current = JSON.stringify(s);
        setDelegation(d);
        setProjectItems(projItems);
        setDelegateItems(delItems);
        setLoading(false);
      })
      .catch(e => {
        if (e.name !== 'AbortError') { setLoadError(e.message); setLoading(false); }
      });
    return () => controller.abort();
  }, []);

  // При открытии переводим фокус в диалог и запоминаем исходный элемент. После закрытия пользователь
  // сможет продолжить работу с клавиатуры на прежнем месте.
  useEffect(() => {
    const opener = document.activeElement;
    dialogRef.current?.focus();
    return () => opener?.focus?.();
  }, []);

  // Запоминаем прежний режим прокрутки страницы. При закрытии диалога восстанавливаем именно его,
  // поскольку Jira могла ограничить прокрутку ещё до открытия.
  useEffect(() => {
    const previous = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => { document.body.style.overflow = previous; };
  }, []);

  // Настройки и наблюдение используют один снимок. У замещения свой запрос
  // и свой черновик, поэтому проверяем его даже после сохранения других вкладок.
  const isDirty = useCallback(
    () => delegationDirty || (settings !== null && JSON.stringify(settings) !== savedSettingsRef.current),
    [delegationDirty, settings]);

  const handleClose = useCallback(() => {
    // eslint-disable-next-line no-alert
    if (isDirty() && !window.confirm('Есть несохранённые изменения. Закрыть окно?')) return;
    onClose();
  }, [isDirty, onClose]);

  useEffect(() => {
    /**
     * @param e событие клавиатуры для проверки нажатой клавиши
     */
    function handlePageKey(e) {
      if (e.target === document.body || e.target === document.documentElement) handleDialogEscape(e, handleClose);
    }
    document.addEventListener('keydown', handlePageKey);
    return () => document.removeEventListener('keydown', handlePageKey);
  }, [handleClose]);

  /**
   * @param e событие клавиатуры для проверки нажатой клавиши
   */
  function handleDialogKeyDown(e) {
    if (e.key === 'Escape') {
      handleDialogEscape(e, handleClose);
      return;
    }
    if (e.key !== 'Tab' || !dialogRef.current) return;
    const focusable = [...dialogRef.current.querySelectorAll(
      'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])')]
      .filter(el => el.tabIndex >= 0 && !el.matches(':disabled') && !el.closest('[inert]')
        && el.getClientRects().length && getComputedStyle(el).visibility === 'visible');
    if (!focusable.length) { e.preventDefault(); dialogRef.current.focus(); return; }
    const outside = !focusable.includes(document.activeElement);
    const first = focusable[0];
    const last = focusable[focusable.length - 1];
    if (!e.shiftKey && (outside || document.activeElement === last)) {
      e.preventDefault();
      first.focus();
    } else if (e.shiftKey && (outside || document.activeElement === first)) {
      e.preventDefault();
      last.focus();
    }
  }

  // «Наблюдение» показываем только когда администратор включил рассылку
  // об изменениях задач: иначе на вкладке нечего настраивать
  const tabs = [
    ['settings', 'Настройки'],
    ...(settings?.watchersEnabled === true ? [['watching', 'Наблюдение']] : []),
    ...(delegation?.enabled === false ? [] : [['delegation', 'Делегирование']]),
  ];

  // Пока настройки загружаются, не создаём редактируемые поля. Иначе поздний ответ может заменить уже
  // введённые значения.
  /**
   * @returns содержимое активной вкладки диалога
   */
  function renderBody() {
    if (loading) return <div className="in-loading">Загрузка…</div>;
    if (loadError) return <div className="aui-message aui-message-error">{loadError}</div>;
    // При переключении скрываем неактивные вкладки через CSS. Их поля сохраняют
    // введённые значения, в том числе локальные правки списка заместителей.
    return (
      // Панели занимают одну ячейку сетки. Самая высокая задаёт высоту диалога,
      // поэтому при переключении кнопки остаются на месте. Свойство visibility
      // исключает скрытые элементы из порядка обхода клавишей Tab.
      <fieldset disabled={saving} className="in-tab-stack" style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}>
        <div role="tabpanel" id="in-panel-settings" aria-labelledby="in-tab-settings"
             className={'in-tab-layer' + (tab === 'settings' ? ' in-active' : '')}>
          <SettingsTab settings={settings} onChange={setSettings}
                       saving={saving} setSaving={setSaving}
                       telegramBotUsername={settings?.telegramBotUsername}
                       onSaved={saved => { savedSettingsRef.current = JSON.stringify(saved); }} />
        </div>
        {settings?.watchersEnabled === true && (
          <div role="tabpanel" id="in-panel-watching" aria-labelledby="in-tab-watching"
               className={'in-tab-layer' + (tab === 'watching' ? ' in-active' : '')}>
            <WatchingTab saving={saving} setSaving={setSaving} settings={settings} onChange={setSettings} projectItems={projectItems}
                         onSaved={saved => { savedSettingsRef.current = JSON.stringify(saved); }} />
          </div>
        )}
        {delegation?.enabled !== false && (
          <div role="tabpanel" id="in-panel-delegation" aria-labelledby="in-tab-delegation"
               className={'in-tab-layer' + (tab === 'delegation' ? ' in-active' : '')}>
            <DelegationTab delegation={delegation} delegateItems={delegateItems} onSaved={setDelegation}
                           onDirtyChange={setDelegationDirty} />
          </div>
        )}
      </fieldset>
    );
  }

  return (
    <>
      <div className="in-backdrop" onClick={handleClose} />
      <div
        ref={dialogRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby="in-modal-title"
        tabIndex="-1"
        className="in-dialog"
        onKeyDown={handleDialogKeyDown}
      >
        <div className="in-dialog-header">
          <h2 id="in-modal-title" className="in-dialog-title">Настройки уведомлений</h2>
          <button
            type="button"
            className="in-dialog-close"
            onClick={handleClose}
            aria-label="Закрыть"
          >×</button>
        </div>

        <div className="in-dialog-tabs" role="tablist">
          {tabs.map(([id, label]) => (
            <button
              key={id}
              type="button"
              role="tab"
              id={`in-tab-${id}`}
              aria-selected={tab === id}
              aria-controls={`in-panel-${id}`}
              className={`in-dialog-tab${tab === id ? ' in-active' : ''}`}
              onClick={() => setTab(id)}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="in-dialog-body">
          {renderBody()}
        </div>
      </div>
    </>
  );
}
