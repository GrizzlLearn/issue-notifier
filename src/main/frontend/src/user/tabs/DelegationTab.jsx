import React, { useState, useEffect } from 'react';
import { getDelegation, saveDelegation, removeDelegation, resolveUser, apiBase } from '../../api';
import AjsMultiSelect from '../../shared/AjsMultiSelect';
import { resolveItems } from '../utils/resolveItems';
import { useSuccessTimer } from '../hooks/useSuccessTimer';
import StatusBanner from '../components/StatusBanner';

// Совпадает с UserDelegationResource.MAX_DELEGATES: сервер откажет,
// но пользователь должен узнать предел до нажатия «Сохранить».
const MAX_DELEGATES = 5;

/**
 * @param {Object} props Данные компонента.
 * @param props.delegation действующие настройки делегирования
 * @param props.delegateItems выбранные заместители с подписями
 * @param props.onSaved обработчик успешного сохранения
 * @param props.onDirtyChange обработчик изменения признака несохранённых правок
 * @returns {React.ReactNode} вкладка выбора заместителей и срока делегирования
 */
export default function DelegationTab({ delegation, delegateItems, onSaved, onDirtyChange }) {
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState(null);
  const [success, showSuccess] = useSuccessTimer();

  const [toUserKeys, setToUserKeys] = useState(delegation?.toUserKeys ?? []);
  const [activeUntil, setActiveUntil] = useState(delegation?.activeUntil ?? '');
  // AjsMultiSelect читает начальный список только при создании. После сброса правила создаём поле
  // заново, чтобы виджет не показывал прежних делегатов.
  const [pickerItems, setPickerItems] = useState(delegateItems);
  const [pickerKey, setPickerKey] = useState(0);

  useEffect(() => {
    setToUserKeys(delegation?.toUserKeys ?? []);
    setActiveUntil(delegation?.activeUntil ?? '');
  }, [delegation]);

  const today = new Date().toISOString().slice(0, 10);
  const dateInPast = activeUntil !== '' && activeUntil < today;

  useEffect(() => {
    // Замещение сохраняется отдельно. Родитель должен узнать и об обратной правке,
    // когда пользователь вручную вернул исходных заместителей и срок.
    const saved = delegation?.toUserKeys ?? [];
    const changed = toUserKeys.join(',') !== saved.join(',')
      || activeUntil !== (delegation?.activeUntil ?? '');
    onDirtyChange(changed);
  }, [toUserKeys, activeUntil, delegation, onDirtyChange]);

  // Проверяем срок и число заместителей до отправки. Только после успешной записи
  // новый состав становится исходным для проверки несохранённых изменений.
  /**
   * @returns {Promise<void>} завершается после обработки запроса на сохранение
   */
  async function handleSave() {
    if (dateInPast) {
      setError('Дата окончания уже прошла — такая делегация не работает.');
      return;
    }
    if (toUserKeys.length > MAX_DELEGATES) {
      setError(`Получателей не больше ${MAX_DELEGATES} — уберите лишних, иначе сохранить нельзя.`);
      return;
    }
    setSaving(true); setError(null);
    try {
      await saveDelegation({ toUserKeys, activeUntil: activeUntil || null });
      const updated = await getDelegation();
      const items = await resolveItems(updated.toUserKeys || [], resolveUser);
      setPickerItems(items);
      setPickerKey(k => k + 1);
      onSaved(updated);
      showSuccess();
    } catch (e) {
      setError(e.message);
    } finally {
      setSaving(false);
    }
  }

  // Сначала удаляем правило на сервере. При ошибке выбранные пользователи остаются
  // в форме, чтобы можно было повторить попытку.
  /**
   * @returns {Promise<void>} завершается после отмены делегирования
   */
  async function handleRemove() {
    setSaving(true); setError(null);
    try {
      await removeDelegation();
      onSaved({ toUserKeys: [], activeUntil: null });
      setPickerItems([]);
      setPickerKey(k => k + 1);
      showSuccess();
    } catch (e) {
      setError(e.message);
    } finally {
      setSaving(false);
    }
  }

  return (
    <div>
      <p className="in-hint">
        Уведомления будут пересылаться указанному коллеге. Для бессрочного делегирования оставьте дату пустой.
      </p>

      <div className="field-group">
        <label className="label" htmlFor="in-delegate">
          Получатели (не больше {MAX_DELEGATES})
        </label>
        {/*
         * AJS создаёт собственное поле ввода. Блокировки исходного select недостаточно, чтобы исключить
         * редактирование во время запроса.
         */}
        {/*
         * React 17 пропускает логическое значение атрибута inert. Передаём пустую строку, чтобы браузер
         * получил сам атрибут.
         */}
        <div key={pickerKey} inert={saving ? '' : undefined}>
          <AjsMultiSelect id="in-delegate" initialItems={pickerItems} url={`${apiBase()}/users`}
                        ariaLabel="Получатели делегирования" onChange={keys => { if (!saving) setToUserKeys(keys); }} />
        </div>
        {toUserKeys.length > MAX_DELEGATES && (
          <div className="aui-message aui-message-warning" style={{ marginTop: 8 }}>
            Выбрано {toUserKeys.length}: сохранить можно не больше {MAX_DELEGATES} получателей.
          </div>
        )}
      </div>

      <div className="field-group">
        <label className="label" htmlFor="in-until">Активно до (необязательно)</label>
        <input
          id="in-until" disabled={saving}
          className="text"
          type="date"
          value={activeUntil}
          min={today}
          onChange={e => setActiveUntil(e.target.value)}
          aria-invalid={dateInPast}
          style={{ width: '100%' }}
        />
        {dateInPast && (
          <div className="description" style={{ color: '#ae2a19' }}>
            Дата уже прошла — делегация не будет работать.
          </div>
        )}
      </div>

      {toUserKeys.length === 0 && (
        <div className="description">
          {delegation?.toUserKeys?.length > 0
            ? 'Чтобы прекратить пересылку, нажмите «Снять делегацию».'
            : 'Выберите хотя бы одного получателя, чтобы сохранить делегирование.'}
        </div>
      )}

      <div className="in-actions">
        {delegation?.toUserKeys?.length > 0 && (
          <button type="button" className="aui-button aui-button-danger" onClick={handleRemove} disabled={saving}>
            Снять делегацию
          </button>
        )}
        <StatusBanner error={error} success={success} />
        <button
          type="button"
          className="aui-button aui-button-primary in-actions-end"
          onClick={handleSave}
          disabled={saving || toUserKeys.length === 0 || toUserKeys.length > MAX_DELEGATES}
        >
          {saving ? 'Сохранение…' : 'Сохранить'}
        </button>
      </div>
    </div>
  );
}
