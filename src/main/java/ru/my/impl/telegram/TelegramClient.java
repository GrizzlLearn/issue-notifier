package ru.my.impl.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.impl.util.TextLimit;
import ru.my.model.ChannelKeys;
import ru.my.model.JsonUtil;

import javax.annotation.PreDestroy;
import javax.inject.Inject;
import javax.inject.Named;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP-клиент для Telegram Bot API.
 * Токен бота читается из {@link AdminSettingsService} при каждом вызове —
 * изменения вступают в силу без перезапуска плагина.
 */
@Named
public class TelegramClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String API_BASE = "https://api.telegram.org/bot";

    /**
     * Bot API отклоняет слишком длинные сообщения целиком. Ограничиваем текст до вызова sendMessage,
     * чтобы сохранить доступную часть уведомления.
     */
    public static final int MESSAGE_LIMIT = 4096;
    private static final String ELLIPSIS = "\n…";

    /**
     * Учитываем теги, которые создаёт форматировщик. При сокращении сообщения их нужно закрыть в
     * обратном порядке.
     */
    private static final Pattern TAG = Pattern.compile("<(/?)([a-zA-Z]+)[^>]*>");

    /**
     * Проверяем формат токена до построения адреса Bot API. При ошибке {@code URI.create} может включить
     * в исключение весь адрес вместе с секретом.
     */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9:_-]{10,200}");

    private final AdminSettingsService adminSettings;
    private final HttpClient http;
    private final ExecutorService executor;

    /**
     * Создаёт HTTP-клиент для Bot API. Выделенные потоки можно остановить при выгрузке плагина.
     *
     * @param adminSettings общие настройки плагина и каналов доставки
     */
    @Inject
    public TelegramClient(AdminSettingsService adminSettings) {
        this.adminSettings = adminSettings;
        // В Java 17 у HttpClient нет метода close(). Выделяем собственный пул и останавливаем его при
        // выгрузке, чтобы потоки не удерживали загрузчик классов прежней версии.
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "telegram-http");
            t.setDaemon(true);
            return t;
        });
        this.http = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .executor(executor)
                .build();
    }

    /**
     * Опрос с зафиксированным токеном: offset и запрос относятся к одному боту.
     * Если токен не задан — возвращает JSON-ответ с пустым result без HTTP-вызова.
     *
     * @param offset номер первого обновления, которое ещё не обработано
     * @param token токен для авторизации запроса к API
     * @return ответ Bot API в формате JSON или пустой список обновлений в JSON без токена
     * @throws TelegramException если Bot API отклонил запрос или вернул некорректный ответ
     */
    public String getUpdates(long offset, String token) {
        if (token.isBlank()) {
            log.debug("Telegram: getUpdates пропущен — токен бота не задан");
            return "{\"ok\":true,\"result\":[]}";
        }

        requireValidToken(token);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(API_BASE + token + "/getUpdates?offset=" + offset))
                .timeout(TIMEOUT)
                .GET()
                .build();
        HttpResponse<String> resp = execute(req, token);
        if (resp.statusCode() != 200) {
            throw new TelegramException("getUpdates вернул статус " + resp.statusCode());
        }
        if (!parseResponse(resp.body()).path("result").isArray()) {
            throw new TelegramException("Некорректный ответ getUpdates: ожидается массив result");
        }
        return resp.body();
    }

    /**
     * Отправляет подготовленный HTML в указанный чат. Ошибку Bot API передаёт вызывающему коду как
     * {@link TelegramException}.
     *
     * @param chatId числовой идентификатор чата Telegram
     * @param htmlText текст сообщения с разметкой Telegram
     * @throws TelegramException если Bot API отклонил запрос или вернул некорректный ответ
     */
    public void sendMessage(String chatId, String htmlText) {
        sendMessage(chatId, htmlText, Map.of());
    }

    /**
     * Использует токен из проверяемой формы. Если поле пусто, берёт сохранённый токен, чтобы проверить
     * канал без повторного ввода секрета.
     *
     * @param chatId числовой идентификатор чата Telegram
     * @param htmlText текст сообщения с разметкой Telegram
     * @param settings параметры Telegram из проверяемой формы
     * @throws TelegramException если Bot API отклонил запрос или вернул некорректный ответ
     */
    public void sendMessage(String chatId, String htmlText, Map<String, String> settings) {
        String fromForm = settings.get(ChannelKeys.TELEGRAM_BOT_TOKEN);
        String token = fromForm == null
                ? adminSettings.get(ChannelKeys.TELEGRAM_BOT_TOKEN, "")
                : fromForm;
        if (token.isBlank()) {
            throw new TelegramException("Токен Telegram-бота не задан");
        }
        requireValidToken(token);

        String body = "{\"chat_id\":" + JsonUtil.jsonString(chatId)
                + ",\"text\":" + JsonUtil.jsonString(trimToLimit(htmlText))
                + ",\"parse_mode\":\"HTML\"}";

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(API_BASE + token + "/sendMessage"))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resp = execute(req, token);
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new TelegramException("Telegram API вернул статус " + resp.statusCode());
        }
        if (!parseResponse(resp.body()).path("result").isObject()) {
            throw new TelegramException("Некорректный ответ sendMessage: ожидается объект result");
        }
        log.debug("Сообщение отправлено в чат {}", chatId);
    }

    /**
     * Проверяет признак успеха Bot API до извлечения результата операции.
     *
     * @param json исходная строка JSON
     * @return разобранный ответ Telegram с подтверждением успеха
     * @throws TelegramException если Bot API отклонил запрос или вернул некорректный ответ
     */
    public static JsonNode parseResponse(String json) {
        try {
            JsonNode root = json == null ? null : MAPPER.readTree(json);
            if (root == null || !root.isObject() || !root.path("ok").isBoolean()) {
                throw new TelegramException("Некорректный ответ Telegram API");
            }
            if (!root.path("ok").booleanValue()) {
                throw new TelegramException("Telegram API отклонил запрос");
            }
            return root;
        } catch (IOException e) {
            throw new TelegramException("Не удалось прочитать ответ Telegram API");
        }
    }

    /**
     * Обрезает сообщение под лимит Telegram. Обрезать «по живому» нельзя:
     * {@code parse_mode=HTML} требует закрытых тегов, и недописанный
     * {@code <b>} или {@code <pre>} вернул бы 400 вместо доставки — поэтому
     * оборванный тег отбрасывается, а незакрытые закрываются в обратном порядке.
     *
     * @param html текст сообщения с разметкой Telegram
     * @return исходный текст в пределах лимита либо сокращённый HTML с закрытыми тегами
     */
    public static String trimToLimit(String html) {
        if (html == null || html.length() <= MESSAGE_LIMIT) {
            return html;
        }
        String cut = TextLimit.cut(html, MESSAGE_LIMIT - ELLIPSIS.length());
        int lastOpen = cut.lastIndexOf('<');
        if (lastOpen > cut.lastIndexOf('>')) {
            cut = cut.substring(0, lastOpen);
        }
        int lastEntity = cut.lastIndexOf('&');
        if (lastEntity > cut.lastIndexOf(';')) {
            cut = cut.substring(0, lastEntity);
        }
        StringBuilder sb = new StringBuilder(cut).append(ELLIPSIS);
        for (String tag : openTags(cut)) {
            sb.append("</").append(tag).append('>');
        }
        return sb.toString();
    }

    /**
     * Определяет, какие теги остались открытыми после обрезки текста. Вложенные теги нужно закрыть
     * раньше внешних.
     *
     * @param html текст сообщения с разметкой Telegram
     * @return теги в порядке закрытия от внутреннего к внешнему
     */
    private static Deque<String> openTags(String html) {
        Deque<String> stack = new ArrayDeque<>();
        Matcher m = TAG.matcher(html);
        while (m.find()) {
            String name = m.group(2).toLowerCase(java.util.Locale.ROOT);
            if (m.group(1).isEmpty()) {
                stack.push(name);
            } else if (name.equals(stack.peek())) {
                stack.pop();
            }
        }
        return stack;
    }

    /**
     * Отклоняет некорректный токен до создания URI. Так в сообщении об ошибке не окажется адрес запроса
     * с секретом.
     *
     * @param token токен для авторизации запроса к API
     * @throws TelegramException если токен не подходит для адреса запроса
     */
    private static void requireValidToken(String token) {
        if (!TOKEN.matcher(token).matches()) {
            throw new TelegramException(
                    "Токен Telegram-бота содержит недопустимые символы — проверьте, "
                    + "что он скопирован без пробелов и переводов строки");
        }
    }

    /**
     * Останавливает потоки клиента при выгрузке плагина. Иначе после обновления они могут продолжать
     * удерживать прежний загрузчик классов.
     */
    @PreDestroy
    public void destroy() {
        executor.shutdownNow();
    }

    /**
     * Единственная точка выхода в сеть — здесь и логируется весь обмен с Bot API.
     * Путь URL содержит токен бота, поэтому в лог он идёт только через {@link #mask}.
     * Тела запросов не пишем: в них уходит текст задач и комментариев.
     *
     * @param req HTTP-запрос к внешнему сервису
     * @param token токен для авторизации запроса к API
     * @return ответ Bot API до проверки его содержимого
     * @throws TelegramException если запрос прерван или произошла сетевая ошибка
     */
    private HttpResponse<String> execute(HttpRequest req, String token) {
        String path = mask(req.uri().getPath(), token);
        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            log.debug("Telegram {} {} → {} за {} мс",
                    req.method(), path, resp.statusCode(), elapsedMs(startedAt));
            return resp;
        } catch (IOException e) {
            log.debug("Telegram {} {} → сбой за {} мс: {}",
                    req.method(), path, elapsedMs(startedAt), mask(e.getMessage(), token));
            // URL запроса содержит токен бота. Не передаём исходное исключение выше, поскольку журнал
            // может вывести адрес вместе со стеком вызовов. Имя класса помогает отличить отказ
            // соединения от тайм-аута.
            throw new TelegramException("Ошибка HTTP-запроса (" + e.getClass().getSimpleName() + "): "
                    + mask(e.getMessage(), token));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Telegram {} {} прерван за {} мс", req.method(), path, elapsedMs(startedAt));
            throw new TelegramException("HTTP-запрос прерван", e);
        }
    }

    /**
     * Вычисляет длительность запроса по монотонным часам. Перевод системных часов не влияет на
     * измерение.
     *
     * @param startedAt время начала операции по монотонным часам в наносекундах
     * @return прошедшее время в миллисекундах
     */
    private static long elapsedMs(long startedAt) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    /**
     * Bot API требует токен прямо в пути URL, а сообщение сетевой ошибки часто
     * содержит этот URL — и уезжает в plugin.log. Вырезаем токен из текста.
     *
     * @param message диагностический текст, который может содержать URL с токеном
     * @param token токен для авторизации запроса к API
     * @return текст с маской вместо токена или пустая строка при отсутствии сообщения
     */
    public static String mask(String message, String token) {
        if (message == null) {
            return "";
        }
        return token.isBlank() ? message : message.replace(token, "***");
    }

    public static class TelegramException extends RuntimeException {
        /**
         * Сохраняет причину ошибки запроса для обработки на уровне канала. В тексте ошибки не следует
         * передавать секреты или тело сообщения.
         *
         * @param message текст сообщения
         */
        public TelegramException(String message) { super(message); }
        /**
         * Сохраняет причину ошибки запроса для обработки на уровне канала. В тексте ошибки не следует
         * передавать секреты или тело сообщения.
         *
         * @param message текст сообщения
         * @param cause исходное исключение для диагностики причины
         */
        public TelegramException(String message, Throwable cause) { super(message, cause); }
    }
}
