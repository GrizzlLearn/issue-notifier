package ru.my.impl.util;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.impl.telegram.TelegramClient;
import ru.my.impl.mattermost.MattermostClient;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.net.SocketTimeoutException;
import javax.net.ssl.SSLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Готовит описание сбоя для очереди и администратора. Исходные сообщения исключений могут содержать
 * данные задач, поэтому используются только известные сведения.
 */
public final class NotificationErrors {
    private static final Pattern STATUS = Pattern.compile("(?:Telegram API|Mattermost API|getUpdates) вернул статус ([1-5][0-9]{2})");
    private NotificationErrors() { }

    /**
     * Для диагностики выбирает логин Jira или ключ при отсутствии логина. Заменяет переводы строк
     * пробелами, чтобы одно имя не создало отдельную строку в журнале.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @return логин без переводов строк, ключ пользователя или {@code ?}, если оба отсутствуют
     */
    public static String login(ApplicationUser user) {
        String name = user.getName();
        String label = name == null || name.isBlank() ? user.getKey() : name;
        return label == null ? "?" : label.replace('\r', ' ').replace('\n', ' ');
    }

    /**
     * Связывает ошибку с действием, каналом и логином Jira. Эти данные позволяют различить сбои
     * нескольких отправок одного события.
     *
     * @param action действие либо {@code null} для рассылки изменений полей
     * @param channel канал, для которого выполняется операция
     * @param login логин Jira или ключ адресата для диагностики
     * @param cause исходное исключение для диагностики причины
     * @return исключение с указанием действия, канала и получателя для сводки ошибок
     */
    public static RuntimeException delivery(NotificationAction action, NotificationChannel channel,
                                            String login, Throwable cause) {
        return context((action == null ? "Изменение полей" : action.title()) + "; канал " + channel.name()
                + "; получатель " + safe(login, 100), cause);
    }

    /**
     * Передавайте в trustedContext только названия шагов и идентификаторы. Значение попадает в
     * диагностику и не должно содержать текст задачи.
     *
     * @param trustedContext проверенные названия операций и идентификаторы для диагностики
     * @param cause исходное исключение для диагностики причины
     * @return исключение с ограниченным по длине описанием шага и исходной причиной
     */
    public static RuntimeException context(String trustedContext, Throwable cause) {
        return new Context(safe(trustedContext, 300), cause);
    }

    /**
     * Ограничивает диагностику десятью деталями и 4000 единицами UTF-16. Общий предел учитывает
     * вложенные и подавленные исключения.
     *
     * @param failure ошибка, которую нужно учесть при обработке
     * @return краткая сводка для журнала и страницы очереди
     */
    public static String summarize(Throwable failure) {
        List<String> details = new ArrayList<>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(failure, "", details, visited);
        return TextLimit.cut(String.join("\n", details), 4000);
    }

    /**
     * Обходит причины и подавленные исключения. Отмечает уже посещённые объекты, чтобы не зациклиться
     * при взаимных ссылках.
     *
     * @param error исключение, причину которого нужно определить
     * @param prefix описание предшествующего шага обработки
     * @param details накопленные безопасные описания причин сбоя
     * @param visited исключения, которые уже учтены при обходе причин
     */
    private static void collect(Throwable error, String prefix, List<String> details, Set<Throwable> visited) {
        if (error == null || details.size() >= 10 || visited.size() >= 100 || !visited.add(error)) return;
        String context = prefix;
        if (error instanceof Context) {
            context = safe(prefix + error.getMessage() + ": ", 350);
        } else if (error.getCause() == null && error.getSuppressed().length == 0) {
            details.add(context + reason(error));
        }
        collect(error.getCause(), context, details, visited);
        for (Throwable suppressed : error.getSuppressed()) collect(suppressed, context, details, visited);
    }

    /**
     * Если сбои различаются, часть каналов ещё может восстановиться. Сохраняем возможность
     * автоматической попытки для таких отправок.
     *
     * @param failure ошибка, которую нужно учесть при обработке
     * @return {@code true}, если все существенные ошибки вызваны отсутствием номера чата Telegram
     */
    public static boolean onlyMissingChatId(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        var pending = new java.util.ArrayDeque<Throwable>();
        pending.push(failure);
        while (!pending.isEmpty()) {
            Throwable error = pending.pop();
            if (!visited.add(error) || visited.size() > 1000) return false;
            if (error.getCause() != null) pending.push(error.getCause());
            for (Throwable extra : error.getSuppressed()) pending.push(extra);
            if (error.getCause() == null && error.getSuppressed().length == 0
                    && !(error instanceof ru.my.impl.telegram.TelegramNotificationSender.MissingChatId)) return false;
        }
        return true;
    }

    /**
     * Определяет причину по типу исключения и известным кодам ответа. Не копирует произвольные данные
     * из сообщения внешнего сервиса.
     *
     * @param error исключение, причину которого нужно определить
     * @return безопасное описание сбоя для администратора
     */
    private static String reason(Throwable error) {
        if (error instanceof ru.my.impl.telegram.TelegramNotificationSender.MissingChatId) {
            return "Укажите Telegram Chat ID в личных настройках получателя и повторите отправку";
        }
        String message = error.getMessage();
        if (error instanceof TelegramClient.TelegramException || error instanceof MattermostClient.MattermostException) {
            var status = STATUS.matcher(message == null ? "" : message);
            if (status.matches()) {
                String channel = error instanceof TelegramClient.TelegramException ? "Telegram" : "Mattermost";
                return channel + " API: HTTP " + status.group(1);
            }
            if ("Токен Telegram-бота не задан".equals(message)) return "Не задан токен Telegram-бота";
            if (message != null && message.startsWith("Токен Telegram-бота содержит недопустимые символы")) return "Недопустимый токен Telegram-бота";
            if ("Пользователь с таким email не найден в Mattermost".equals(message)) return "Получатель не найден в Mattermost";
            if (message != null && message.matches("Ошибка HTTP-запроса \\(Http(?:Connect)?TimeoutException\\): .*")) return "Истекло время ожидания сети";
            if (message != null && message.matches("Ошибка HTTP-запроса \\(ConnectException\\): .*")) return "Не удалось подключиться к серверу";
            if (message != null && message.matches("Ошибка HTTP-запроса \\(UnknownHostException\\): .*")) return "Не удалось определить адрес сервера";
            if (message != null && message.matches("Ошибка HTTP-запроса \\(SSL(?:Handshake|Protocol|PeerUnverified)?Exception\\): .*")) return "Ошибка защищённого соединения";
            if ("HTTP-запрос прерван".equals(message)) return "Отправка прервана";
        }
        if (error instanceof HttpTimeoutException || error instanceof SocketTimeoutException) return "Истекло время ожидания сети";
        if (error instanceof ConnectException) return "Не удалось подключиться к серверу";
        if (error instanceof UnknownHostException) return "Не удалось определить адрес сервера";
        if (error instanceof SSLException) return "Ошибка защищённого соединения";
        if (error instanceof InterruptedException) return "Отправка прервана";
        if (error instanceof IllegalStateException && message != null) {
            if (message.matches("У .* не указан Telegram Chat ID в настройках уведомлений")) return "Не указан Telegram Chat ID получателя";
            if (message.matches("У пользователя .* не указан email в Jira")) return "Не указан email получателя в Jira";
            if (message.matches("Пользователь .* не найден в Mattermost по (своему email|логину)")) return "Получатель не найден в Mattermost";
            if (message.startsWith("В Jira не настроен исходящий SMTP-сервер")) return "Не настроен исходящий SMTP-сервер Jira";
            if (message.startsWith("Исходящая почта Jira отключена")) return "Исходящая почта Jira отключена";
        }
        return "Ошибка обработки (" + safe(error.getClass().getSimpleName(), 80) + ")";
    }

    /**
     * Ограничивает длину фрагмента диагностики перед включением в общую сводку.
     *
     * @param text исходный текст сообщения
     * @param limit предельная длина текста в единицах UTF-16
     * @return подготовленный фрагмент в пределах ограничения
     */
    private static String safe(String text, int limit) {
        return TextLimit.cut(text == null ? "?" : text.replaceAll("[\\p{Cntrl}]", " "), limit);
    }

    private static final class Context extends RuntimeException {
        /**
         * Связывает описание шага с причиной сбоя. Диагностика использует проверенный контекст вместо
         * произвольного текста причины.
         *
         * @param message текст сообщения
         * @param cause исходное исключение для диагностики причины
         */
        private Context(String message, Throwable cause) { super(message, cause); }
    }
}
