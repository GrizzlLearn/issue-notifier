import React, { useEffect, useRef, useState } from 'react';
import { previewDigest, launchDigest } from '../../api';
import { closeNativeDialog } from '../../shared/dialogEscape';
import { MAP } from '../channels/digestChannels';
import PreviewMessages from './PreviewMessages';

/**
 * В предпросмотр передаём несохранённый черновик. Для отправки нужен идентификатор сохранённого правила,
 * поэтому произвольный текст из редактора не попадёт адресатам.
 *
 * @param {Object} props Данные компонента.
 * @param props.rule параметры правила рассылки
 * @param props.contextId идентификатор контекста правила
 * @param props.contexts контексты проектов в текущей конфигурации
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.dirty есть ли в форме несохранённые изменения
 * @param props.etag версия конфигурации для проверки конкурентных изменений
 * @param props.refresh обработчик обновления данных после операции
 * @returns {React.ReactNode} элементы управления просмотром и запуском рассылки
 */
export default function DigestActions({ rule, contextId, contexts, values, dirty, etag, refresh }) {
  const dialog = useRef(null);
  const controller = useRef(null);
  const [data, setData] = useState(null);
  const [manual, setManual] = useState(false);
  const [personal, setPersonal] = useState(false);
  const [channels, setChannels] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [queued, setQueued] = useState(false);
  useEffect(() => () => controller.current?.abort(), []);

  /**
   * @param launch готовить ли подтверждение запуска
   * @param direct включить ли личные сообщения
   * @param shared включить ли общие каналы
   * @returns {Promise<void>} завершается после подготовки предварительного просмотра
   */
  async function show(launch, direct = rule.personal !== false, shared = !!rule.channelsEnabled) {
    controller.current?.abort();
    const request = new AbortController();
    controller.current = request;
    setManual(launch);
    setPersonal(direct);
    setChannels(shared);
    setError('');
    setData(null);
    if (!dialog.current.open) dialog.current.showModal();
    if (!direct && !shared) return setError('Выберите способ доставки.');
    try {
      const result = await previewDigest({
        contexts: contexts.map(({ id, name, projects, categories }) => ({ id, name, projects, categories })),
        contextId, rule: { ...rule, personal: direct, channelsEnabled: shared }, channelMap: values[MAP] || '{}',
      }, request.signal);
      if (!request.signal.aborted) setData(result);
    } catch (e) {
      if (!request.signal.aborted) setError(e.message);
    }
  }

  /**
   * @returns {Promise<void>} завершается после обработки запроса на запуск
   */
  async function launch() {
    setBusy(true);
    try {
      await launchDigest(rule.id, personal, channels, etag);
      setQueued(true);
      dialog.current.close();
      refresh();
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(false);
    }
  }

  return <>
    <div className="in-digest-tools">
      <button type="button" className="aui-button" onClick={() => show(false)}>Предпросмотр</button>
      <button type="button" className="aui-button" disabled={dirty || !rule.id || !rule.enabled || busy}
        onClick={() => show(true)}>Запустить сейчас</button>
      {(dirty || !rule.id) ? <span>Перед запуском сохраните изменения.</span> :
        !rule.enabled && <span>Для запуска включите рассылку.</span>}
      {queued && <span role="status">Запуск принят. Обновите историю для проверки результата.</span>}
    </div>
    <dialog ref={dialog} className="in-template-dialog" aria-label="Предпросмотр рассылки"
      onClose={() => controller.current?.abort()} onCancel={e => { if (busy) e.preventDefault(); }}
      onKeyDown={busy ? undefined : closeNativeDialog}>
      <h2>{manual ? 'Запустить рассылку' : 'Предпросмотр'} «{rule.name}»{manual ? '?' : ''}</h2>
      <p>Показаны только доступные вам задачи. В личные сообщения попадут задачи, доступные получателю. В каналы могут попасть и недоступные вам задачи без уровня безопасности.</p>
      {dirty && <p>Используются черновик правила, карта каналов и сохранённые настройки подключения.</p>}
      {manual && <div className="in-digest-tools">
        {rule.personal !== false && <label className="in-check"><input type="checkbox" checked={personal}
          disabled={busy} onChange={e => show(true, e.target.checked, channels)} />Личные уведомления</label>}
        {rule.channelsEnabled && <label className="in-check"><input type="checkbox" checked={channels}
          disabled={busy} onChange={e => show(true, personal, e.target.checked)} />Каналы Mattermost</label>}
      </div>}
      {error ? <p role="alert">{error}</p> : data ? <PreviewMessages data={data} /> : <p>Подбираем задачи…</p>}
      <div className="in-digest-tools">
        <button type="button" className="aui-button" disabled={busy} onClick={() => dialog.current.close()}>Закрыть</button>
        {manual && <button type="button" className="aui-button aui-button-primary"
          disabled={busy || dirty || !data || !!error || (!channels && !personal)} onClick={launch}>
          {busy ? 'Запускаем…' : 'Запустить рассылку'}</button>}
      </div>
    </dialog>
  </>;
}
