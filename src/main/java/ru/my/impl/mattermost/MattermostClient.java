package ru.my.impl.mattermost;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.model.ChannelKeys;
import ru.my.impl.util.TextLimit;
import ru.my.model.JsonUtil;

import javax.annotation.PreDestroy;
import javax.inject.Inject;
import javax.inject.Named;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * HTTP-клиент для Mattermost API.
 * Конфигурация (domain, token, botId) читается из {@link AdminSettingsService}
 * при каждом вызове — изменения вступают в силу без перезапуска плагина.
 */
@Named
public class MattermostClient {

    private static final Logger log = LoggerFactory.getLogger(MattermostClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Предел длины поста Mattermost — 16383 символа; берём с запасом. */
    public static final int MESSAGE_LIMIT = 16_000;
    private static final String ELLIPSIS = "\n…";

    private final AdminSettingsService adminSettings;
    private final HttpClient http;
    private final ExecutorService executor;

    /**
     * Кеш {@code email → channelId}. Direct-канал бот↔пользователь создаётся один раз
     * и не меняется, а без кеша каждое сообщение каждому получателю стоило двух
     * синхронных HTTP-запросов: на двадцать получателей — сорок вызовов по 10 секунд
     * таймаута на пуле из 2–4 потоков.
     * <p>
     * Кеш локальный, а не кластерный: это запоминание неизменного факта из
     * Mattermost, инвалидировать его между нодами нечем и незачем.
     */
    private final Cache<String, String> channelIds = CacheBuilder.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(12, TimeUnit.HOURS)
            .build();

    @Inject
    public MattermostClient(AdminSettingsService adminSettings) {
        this.adminSettings = adminSettings;
        // свой executor, чтобы погасить потоки при выгрузке бандла: в Java 17
        // у HttpClient нет close(), и его собственный пул держал бы
        // classloader старого плагина после каждого обновления
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "mattermost-http");
            t.setDaemon(true);
            return t;
        });
        this.http = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .executor(executor)
                .build();
    }

    public Map<String, String> configuration() {
        return adminSettings.mattermostConfiguration();
    }

    /**
     * Возвращает id прямого канала бот↔пользователь.
     * Создаёт канал, если не существует (запрос идемпотентен).
     * Возвращает empty если пользователь с таким email не найден в Mattermost.
     */
    public Optional<String> findDirectChannelId(String email, Map<String, String> settings) {
        return findChannel("email", email, settings);
    }

    public Optional<String> findByUsername(String username, Map<String, String> settings) {
        return findChannel("username", username, settings);
    }

    private Optional<String> findChannel(String field, String address, Map<String, String> settings) {
        String key = cacheKey(field, address, settings);
        String cached = channelIds.getIfPresent(key);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<String> channelId = resolveDirectChannelId(field, address, settings);
        channelId.ifPresentOrElse(
                id -> {
                    channelIds.put(key, id);
                    log.debug("Mattermost: канал для {} найден и закеширован ({})", address, id);
                },
                () -> log.debug("Mattermost: пользователь {} не найден", address));
        return channelId;
    }

    /**
     * Ключ кеша канала: адрес получателя плюс сервер и бот, от которых этот id
     * получен. Без них смена домена или бота-отправителя оставляла бы в кеше
     * до 12 часов id каналов чужого сервера.
     */
    private String cacheKey(String field, String address, Map<String, String> settings) {
        return value(ChannelKeys.MATTERMOST_DOMAIN, settings) + '\u0000'
                + value(ChannelKeys.MATTERMOST_BOT_ID, settings) + '\u0000' + field + '/' + address;
    }

    /**
     * Проверочная отправка с админ-страницы: домен, токен и botId берутся из формы.
     * Кеш каналов не используется — проверяют, как правило, другой сервер или токен,
     * и записывать результат проверки в рабочий кеш нельзя.
     */
    public void sendTest(String email, String text, Map<String, String> settings) {
        sendTestTo("email", email, text, settings);
    }

    public void sendTestByUsername(String username, String text, Map<String, String> settings) {
        sendTestTo("username", username, text, settings);
    }

    private void sendTestTo(String field, String address, String text, Map<String, String> settings) {
        if (settings.keySet().containsAll(java.util.Set.of(ChannelKeys.MATTERMOST_DOMAIN, ChannelKeys.MATTERMOST_TOKEN, ChannelKeys.MATTERMOST_BOT_ID))) {
            sendTestSnapshot(field, address, text, Map.copyOf(settings));
            return;
        }
        Map<String, String> merged = new java.util.HashMap<>(configuration());
        settings.forEach((key, value) -> { if (value != null && !value.isBlank()) merged.put(key, value); });
        sendTestSnapshot(field, address, text, Map.copyOf(merged));
    }

    private void sendTestSnapshot(String field, String address, String text, Map<String, String> settings) {
        String channelId = resolveDirectChannelId(field, address, settings)
                .orElseThrow(() -> new MattermostException(
                        "username".equals(field) ? "Пользователь с таким логином не найден в Mattermost"
                                : "Пользователь с таким email не найден в Mattermost"));
        postMessage(value(ChannelKeys.MATTERMOST_DOMAIN, settings),
                value(ChannelKeys.MATTERMOST_TOKEN, settings), channelId, text);
    }

    /** Значение настройки: из формы, а если там пусто — из сохранённых настроек. */
    private String value(String key, Map<String, String> settings) {
        String fromForm = settings.get(key);
        return fromForm == null ? "" : fromForm;
    }

    private Optional<String> resolveDirectChannelId(String field, String address, Map<String, String> settings) {
        String domain = value(ChannelKeys.MATTERMOST_DOMAIN, settings);
        String token  = value(ChannelKeys.MATTERMOST_TOKEN, settings);
        String botId  = value(ChannelKeys.MATTERMOST_BOT_ID, settings);

        HttpResponse<String> userResp = get(domain, token,
                "/api/v4/users/" + field + "/" + URLEncoder.encode(address, StandardCharsets.UTF_8));
        if (userResp.statusCode() == 404) {
            return Optional.empty();
        }
        requireSuccess(userResp, "username".equals(field) ? "поиск по логину" : "поиск по email");
        String userId = extractId(userResp.body());

        // POST /api/v4/channels/direct — идемпотентно, возвращает существующий канал
        String body = "[" + JsonUtil.jsonString(botId) + "," + JsonUtil.jsonString(userId) + "]";
        HttpResponse<String> chanResp = post(domain, token, "/api/v4/channels/direct", body);
        requireSuccess(chanResp, "открытие личного канала");

        return Optional.of(extractId(chanResp.body()));
    }

    /**
     * Сбрасывает кеш канала: пользователя могли удалить или пересоздать в Mattermost,
     * и тогда сохранённый id перестаёт работать до следующего резолва.
     */
    public void forgetChannel(String email, Map<String, String> settings) {
        channelIds.invalidate(cacheKey("email", email, settings));
    }

    void forgetUsername(String username, Map<String, String> settings) {
        channelIds.invalidate(cacheKey("username", username, settings));
    }

    /**
     * Получает открытые и закрытые каналы бота из всех команд одним запросом.
     * Для совпадающих имён вызывающий код должен потребовать ID канала.
     *
     * @param settings настройки подключения для текущей отправки
     * @return соответствие имени или ID канала его ID. Пустая строка означает неоднозначное имя
     * @throws MattermostException если запрос завершился ошибкой или ответ не удалось прочитать
     */
    public Map<String, String> channelDirectory(Map<String, String> settings) {
        var response = get(value(ChannelKeys.MATTERMOST_DOMAIN, settings),
                value(ChannelKeys.MATTERMOST_TOKEN, settings), "/api/v4/users/me/channels");
        requireSuccess(response, "список каналов");
        try {
            return indexChannels(MAPPER.readTree(response.body()));
        } catch (java.io.IOException e) {
            throw new MattermostException("Не удалось прочитать список каналов", e);
        }
    }

    /**
     * Исключает архивные каналы, личные и групповые чаты.
     * При совпадении имён сохраняет доступ по ID каждого канала.
     */
    public static Map<String, String> indexChannels(JsonNode channels) {
        Map<String, String> result = new java.util.HashMap<>();
        for (var channel : channels) {
            String type = channel.path("type").asText();
            if ((!type.equals("O") && !type.equals("P")) || channel.path("delete_at").asLong() != 0) continue;
            String id = channel.path("id").asText();
            result.merge(id, id, (a, b) -> a.equals(b) ? a : "");
            result.merge(channel.path("name").asText(), id, (a, b) -> a.equals(b) ? a : "");
        }
        return result;
    }

    /** Отправляет сообщение в канал. Бросает {@link MattermostException} при сбое. */
    public void sendMessage(String channelId, String text) {
        sendMessage(channelId, text, configuration());
    }

    public void sendMessage(String channelId, String text, Map<String, String> settings) {
        postMessage(value(ChannelKeys.MATTERMOST_DOMAIN, settings),
                value(ChannelKeys.MATTERMOST_TOKEN, settings), channelId, text);
    }

    private void postMessage(String domain, String token, String channelId, String text) {
        String body = "{\"channel_id\":" + JsonUtil.jsonString(channelId)
                + ",\"message\":" + JsonUtil.jsonString(trimToLimit(text)) + "}";
        requireSuccess(post(domain, token, "/api/v4/posts", body), "отправка сообщения");
        log.debug("Сообщение отправлено в канал {}", channelId);
    }

    /** ponytail: HttpClient в Java 17 не закрывается — гасим хотя бы его пул потоков. */
    @PreDestroy
    public void destroy() {
        executor.shutdownNow();
    }

    // ---- HTTP-обёртки ----

    private HttpResponse<String> get(String domain, String token, String path) {
        return execute(HttpRequest.newBuilder()
                .uri(URI.create(domain + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .GET().build());
    }

    private HttpResponse<String> post(String domain, String token, String path, String body) {
        return execute(HttpRequest.newBuilder()
                .uri(URI.create(domain + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build());
    }

    /**
     * Единственная точка выхода в сеть — здесь и логируется весь обмен с Mattermost.
     * Тела запросов не пишем: в них уходит текст задач и комментариев.
     */
    private HttpResponse<String> execute(HttpRequest req) {
        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            log.debug("Mattermost {} {} → {} за {} мс",
                    req.method(), req.uri().getPath(), resp.statusCode(), elapsedMs(startedAt));
            return resp;
        } catch (IOException e) {
            log.debug("Mattermost {} {} → сбой за {} мс: {}",
                    req.method(), req.uri().getPath(), elapsedMs(startedAt), e.getMessage());
            throw new MattermostException("Ошибка HTTP-запроса: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Mattermost {} {} прерван за {} мс",
                    req.method(), req.uri().getPath(), elapsedMs(startedAt));
            throw new MattermostException("HTTP-запрос прерван", e);
        }
    }

    private static long elapsedMs(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    /**
     * Тело ответа в текст исключения не попадает: оно уходит администратору в поле
     * {@code error} проверочной отправки и в plugin.log, а домен задаёт он же —
     * это превращало проверку канала в чтение ответов произвольного хоста.
     */
    private static void requireSuccess(HttpResponse<String> resp, String operation) {
        int status = resp.statusCode();
        if (status < 200 || status >= 300) {
            log.warn("Mattermost: {}, HTTP {}", operation, status);
            throw new MattermostException("Mattermost API вернул статус " + status);
        }
    }

    public static String extractId(String json) {
        try {
            JsonNode root = json == null ? null : MAPPER.readTree(json);
            JsonNode id = root == null ? null : root.get("id");
            if (id != null && id.isTextual() && !id.textValue().isBlank()) {
                return id.textValue();
            }
        } catch (IOException e) {
            // Не включаем ответ сервера в исключение.
        }
        throw new MattermostException("Некорректный ответ Mattermost: ожидается строковое поле 'id'");
    }

    /**
     * Обрезает сообщение под предел поста Mattermost: длинное правка описания
     * иначе даёт 400 на каждом получателе. Если обрезали внутри блока кода,
     * забор закрывается — иначе остаток сообщения рендерится как код.
     */
    public static String trimToLimit(String text) {
        if (text == null || text.length() <= MESSAGE_LIMIT) {
            return text;
        }
        String cut = TextLimit.cut(text, MESSAGE_LIMIT - ELLIPSIS.length());
        StringBuilder sb = new StringBuilder(cut).append(ELLIPSIS);
        if (countFences(cut) % 2 != 0) {
            sb.append("\n```");
        }
        return sb.toString();
    }

    private static int countFences(String text) {
        int count = 0;
        for (int i = text.indexOf("```"); i >= 0; i = text.indexOf("```", i + 3)) {
            count++;
        }
        return count;
    }

    public static class MattermostException extends RuntimeException {
        public MattermostException(String message) { super(message); }
        public MattermostException(String message, Throwable cause) { super(message, cause); }
    }
}
