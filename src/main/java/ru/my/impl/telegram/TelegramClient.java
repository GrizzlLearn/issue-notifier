package ru.my.impl.telegram;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.impl.util.TextLimit;
import ru.my.model.ChannelKeys;
import ru.my.model.JsonUtil;

import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;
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

    /** Лимит sendMessage у Bot API; более длинное сообщение отбивается с 400. */
    static final int MESSAGE_LIMIT = 4096;
    private static final String ELLIPSIS = "\n…";

    /** Теги, которые ставит форматтер: {@code <b>}, {@code <s>}, {@code <pre>}. */
    private static final Pattern TAG = Pattern.compile("<(/?)([a-zA-Z]+)[^>]*>");

    /**
     * Токен бота имеет вид {@code 123456:AAH...}. Проверяем до сборки URL: пробел
     * или перевод строки в токене роняет {@code URI.create} исключением, в текст
     * которого JDK вкладывает весь URL — то есть сам токен, и он уезжает в лог.
     */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9:_-]{10,200}");

    private final AdminSettingsService adminSettings;
    private final HttpClient http;
    private final ExecutorService executor;

    @Inject
    public TelegramClient(AdminSettingsService adminSettings) {
        this.adminSettings = adminSettings;
        // свой executor, чтобы погасить потоки при выгрузке бандла: в Java 17
        // у HttpClient нет close(), и его собственный пул держал бы
        // classloader старого плагина после каждого обновления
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
     */
    String getUpdates(long offset, String token) {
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

    /** Отправляет HTML-сообщение в указанный чат. Бросает {@link TelegramException} при сбое. */
    public void sendMessage(String chatId, String htmlText) {
        sendMessage(chatId, htmlText, Map.of());
    }

    /**
     * То же, но токен берётся из {@code settings} (несохранённая форма админ-страницы),
     * а если там пусто — из сохранённых настроек. Используется проверочной отправкой.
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

    static JsonNode parseResponse(String json) {
        try {
            JsonNode root = json == null ? null : MAPPER.readTree(json);
            if (root == null || !root.isObject() || !root.path("ok").isBoolean()) {
                throw new TelegramException("Некорректный ответ Telegram API");
            }
            if (!root.path("ok").booleanValue()) {
                throw new TelegramException("Telegram API отклонил запрос");
            }
            return root;
        } catch (JacksonException e) {
            throw new TelegramException("Не удалось прочитать ответ Telegram API");
        }
    }

    /**
     * Обрезает сообщение под лимит Telegram. Обрезать «по живому» нельзя:
     * {@code parse_mode=HTML} требует закрытых тегов, и недописанный
     * {@code <b>} или {@code <pre>} вернул бы 400 вместо доставки — поэтому
     * оборванный тег отбрасывается, а незакрытые закрываются в обратном порядке.
     */
    static String trimToLimit(String html) {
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

    /** Незакрытые теги обрезанного текста, в порядке закрытия — сначала внутренний. */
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
     * Токен, которым нельзя собрать URL, до сети не доводим: сообщение
     * {@link IllegalArgumentException} от {@code URI.create} содержит весь URL
     * вместе с токеном и маскированию уже не подлежит.
     */
    private static void requireValidToken(String token) {
        if (!TOKEN.matcher(token).matches()) {
            throw new TelegramException(
                    "Токен Telegram-бота содержит недопустимые символы — проверьте, "
                    + "что он скопирован без пробелов и переводов строки");
        }
    }

    /** ponytail: HttpClient в Java 17 не закрывается — гасим хотя бы его пул потоков. */
    @PreDestroy
    public void destroy() {
        executor.shutdownNow();
    }

    /**
     * Единственная точка выхода в сеть — здесь и логируется весь обмен с Bot API.
     * Путь URL содержит токен бота, поэтому в лог он идёт только через {@link #mask}.
     * Тела запросов не пишем: в них уходит текст задач и комментариев.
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
            // cause не тащим: в сообщении исходного IOException остаётся URL с токеном,
            // и log.error(..., e) выше по стеку напечатал бы его вместе со стектрейсом
            // класс исключения остаётся в тексте: у ConnectException и
            // HttpTimeoutException сообщение часто пустое, а причина нужна админу
            throw new TelegramException("Ошибка HTTP-запроса (" + e.getClass().getSimpleName() + "): "
                    + mask(e.getMessage(), token));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Telegram {} {} прерван за {} мс", req.method(), path, elapsedMs(startedAt));
            throw new TelegramException("HTTP-запрос прерван", e);
        }
    }

    private static long elapsedMs(long startedAt) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    /**
     * Bot API требует токен прямо в пути URL, а сообщение сетевой ошибки часто
     * содержит этот URL — и уезжает в plugin.log. Вырезаем токен из текста.
     */
    static String mask(String message, String token) {
        if (message == null) {
            return "";
        }
        return token.isBlank() ? message : message.replace(token, "***");
    }

    public static class TelegramException extends RuntimeException {
        public TelegramException(String message) { super(message); }
        public TelegramException(String message, Throwable cause) { super(message, cause); }
    }
}
