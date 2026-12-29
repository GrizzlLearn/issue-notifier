// На каждой странице Jira нужен только обработчик пункта «Уведомления». React и сам диалог загружаем
// через WRM.require при первом обращении. Webpack подставляет ключ плагина из pom.xml, чтобы запрос
// указывал на ресурс установленной версии.
const BUNDLE = `wrc!${__PLUGIN_KEY__}:user-settings-resources`;

/**
 * Заменяем адрес ссылки до первого нажатия. Иначе Jira может начать переход до вызова нашего
 * обработчика, и пользователь потеряет текущую страницу.
 *
 * @returns true, если ссылка найдена и её адрес заменён
 */
function patchNavLink() {
  const el = document.getElementById('issue-notifier-nav-link');
  if (el) { el.setAttribute('href', '#'); return true; }
  return false;
}

if (!patchNavLink()) {
  // Jira может добавить ссылку после выполнения скрипта. Ждём появления элемента ограниченное время,
  // поскольку у пользователя без доступа этой ссылки не будет.
  const obs = new MutationObserver(() => { if (patchNavLink()) obs.disconnect(); });
  obs.observe(document.documentElement, { childList: true, subtree: true });
  setTimeout(() => obs.disconnect(), 15000);
}

let loading = false;

/**
 * Первое нажатие запускает загрузку модуля. После регистрации ISSUE_NOTIFIER_OPEN открываем диалог без
 * повторного нажатия.
 */
function openSettings() {
  if (loading) return;
  if (window.ISSUE_NOTIFIER_OPEN) { window.ISSUE_NOTIFIER_OPEN(); return; }
  loading = true;
  let finished = false;
  const timer = setTimeout(fail, 15000);
  // Ответ загрузчика и таймер могут прийти в любом порядке. Только первый
  // завершает попытку, иначе после ошибки окно могло бы открыться само.
  /**
   * @returns true при первом завершении загрузки и false при повторном вызове
   */
  function finish() {
    if (finished) return false;
    finished = true;
    clearTimeout(timer);
    loading = false;
    return true;
  }
  // При ранней ошибке загрузки компонент уведомлений Jira ещё может быть недоступен. В этом случае
  // показываем сообщение средствами браузера.
  function fail() {
    if (!finish()) return;
    const message = 'Не удалось загрузить настройки уведомлений. Нажмите ещё раз.';
    if (window.AJS?.flag) window.AJS.flag({ type: 'error', body: message });
    else window.alert(message);
  }
  try {
    const pending = window.WRM.require(BUNDLE, () => {
      if (!window.ISSUE_NOTIFIER_OPEN) fail();
      else if (finish()) window.ISSUE_NOTIFIER_OPEN();
    });
    pending?.then?.(undefined, fail);
  } catch {
    fail();
  }
}

document.addEventListener('click', e => {
  const link = e.target.closest && e.target.closest('#issue-notifier-nav-link');
  if (!link) return;
  e.preventDefault();
  openSettings();
}, true);
