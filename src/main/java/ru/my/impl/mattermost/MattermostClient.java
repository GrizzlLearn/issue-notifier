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

    /**
     * Оставляем запас до ограничения длины сообщения Mattermost. Он нужен для завершения разметки при
     * сокращении текста.
     */
    public static final int MESSAGE_LIMIT = 16_000;
    private static final String ELLIPSIS = "\n…";

    private final AdminSettingsService adminSettings;
    private final HttpClient http;
    private final ExecutorService executor;

    /**
     * Хранит до 10 000 идентификаторов личных каналов на текущем узле в течение 12 часов. Повторная
     * отправка может обойтись без поиска пользователя и создания личного канала. После ошибки отправки
     * устаревшую привязку можно удалить.
     */
    private final Cache<String, String> channelIds = CacheBuilder.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(12, TimeUnit.HOURS)
            .build();

    /**
     * Создаёт HTTP-клиент с отдельным пулом потоков. Параметры подключения читает перед отправкой,
     * чтобы учитывать сохранённые изменения без перезапуска.
     *
     * @param adminSettings общие настройки плагина и каналов доставки
     */
    @Inject
    public MattermostClient(AdminSettingsService adminSettings) {
        this.adminSettings = adminSettings;
        // В Java 17 у HttpClient нет метода close(). Выделяем собственный пул и останавливаем его при
        // выгрузке, чтобы потоки не удерживали загрузчик классов прежней версии.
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

    /**
     * Читает подключение перед началом отправки. Передайте тот же снимок при поиске адресата и
     * публикации.
     *
     * @return согласованные параметры подключения Mattermost
     */
    public Map<String, String> configuration() {
        return adminSettings.mattermostConfiguration();
    }

    /**
     * Ищет пользователя по почте и получает его личный канал с ботом. При необходимости Mattermost
     * создаёт канал. Если пользователь не найден, метод возвращает пустой {@link Optional}.
     *
     * @param email почтовый адрес, по которому бот ищет пользователя в Mattermost
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @return идентификатор личного канала или пустой {@link Optional}, если пользователь не найден
     * @throws MattermostException если запрос поиска или создания канала завершился ошибкой
     */
    public Optional<String> findDirectChannelId(String email, Map<String, String> settings) {
        return findChannel("email", email, settings);
    }

    /**
     * Ищет личный канал по логину Mattermost. Использует отдельную запись кеша, чтобы не смешать
     * поиск по логину и почте.
     *
     * @param username логин в Mattermost после преобразования для стенда
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @return ID личного канала или пустой {@link Optional}, если адресат не найден
     * @throws MattermostException если запрос поиска или создания канала завершился ошибкой
     */
    public Optional<String> findByUsername(String username, Map<String, String> settings) {
        return findChannel("username", username, settings);
    }

    /**
     * Сохраняет только успешный поиск личного канала. Если администратор создаст отсутствующую
     * учётную запись в Mattermost, следующая отправка сможет найти её без ожидания очистки кеша.
     *
     * @param field поле поиска Mattermost, {@code email} или {@code username}
     * @param address адрес почты или логин, соответствующий способу поиска
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @return идентификатор из кеша или API, пустой {@link Optional} для неизвестного адресата
     * @throws MattermostException если запрос поиска или создания канала завершился ошибкой
     */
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
     * Формирует ключ для поиска личного канала. Один адрес может принадлежать разным пользователям на
     * разных серверах. После смены сервера или бота клиент должен заново определить канал. Токен в
     * ключ не входит.
     *
     * @param field поле поиска Mattermost, {@code email} или {@code username}
     * @param address адрес почты или логин, соответствующий способу поиска
     * @param settings снимок подключения, из которого берутся URL сервера и ID бота
     * @return ключ локального кеша из адреса сервера, ID бота, способа поиска и адреса получателя
     */
    private String cacheKey(String field, String address, Map<String, String> settings) {
        return value(ChannelKeys.MATTERMOST_DOMAIN, settings) + '\u0000'
                + value(ChannelKeys.MATTERMOST_BOT_ID, settings) + '\u0000' + field + '/' + address;
    }

    /**
     * Проверяет параметры из формы без обращения к кешу личных каналов. Сохранённая привязка могла
     * относиться к другому серверу или боту.
     *
     * @param email адрес электронной почты получателя
     * @param text текст публикации до ограничения длины
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @throws MattermostException если пользователь не найден или пробное сообщение не удалось
     *     отправить
     */
    public void sendTest(String email, String text, Map<String, String> settings) {
        sendTestTo("email", email, text, settings);
    }

    /**
     * Проверяет доставку по логину на стенде. Обходит кеш действующих подключений даже при совпадении
     * имени бота.
     *
     * @param username логин в Mattermost после преобразования для стенда
     * @param text текст публикации до ограничения длины
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @throws MattermostException если пользователь не найден или пробное сообщение не удалось
     *     отправить
     */
    public void sendTestByUsername(String username, String text, Map<String, String> settings) {
        sendTestTo("username", username, text, settings);
    }

    /**
     * Для полной конфигурации использует копию переданных параметров. Если часть ключей отсутствует,
     * дополняет сохранённые настройки непустыми полями формы.
     *
     * @param field поле поиска Mattermost, {@code email} или {@code username}
     * @param address адрес почты или логин, соответствующий способу поиска
     * @param text текст публикации до ограничения длины
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @throws MattermostException если пользователь не найден или пробное сообщение не удалось
     *     отправить
     */
    private void sendTestTo(String field, String address, String text, Map<String, String> settings) {
        if (settings.keySet().containsAll(java.util.Set.of(ChannelKeys.MATTERMOST_DOMAIN, ChannelKeys.MATTERMOST_TOKEN, ChannelKeys.MATTERMOST_BOT_ID))) {
            sendTestSnapshot(field, address, text, Map.copyOf(settings));
            return;
        }
        Map<String, String> merged = new java.util.HashMap<>(configuration());
        settings.forEach((key, value) -> { if (value != null && !value.isBlank()) merged.put(key, value); });
        sendTestSnapshot(field, address, text, Map.copyOf(merged));
    }

    /**
     * Выполняет поиск и публикацию с одним снимком подключения. Смена настроек между запросами не
     * меняет адрес сервера и бота.
     *
     * @param field поле поиска Mattermost, {@code email} или {@code username}
     * @param address адрес почты или логин, соответствующий способу поиска
     * @param text текст публикации до ограничения длины
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @throws MattermostException если пользователь не найден или пробное сообщение не удалось
     *     отправить
     */
    private void sendTestSnapshot(String field, String address, String text, Map<String, String> settings) {
        String channelId = resolveDirectChannelId(field, address, settings)
                .orElseThrow(() -> new MattermostException(
                        "username".equals(field) ? "Пользователь с таким логином не найден в Mattermost"
                                : "Пользователь с таким email не найден в Mattermost"));
        postMessage(value(ChannelKeys.MATTERMOST_DOMAIN, settings),
                value(ChannelKeys.MATTERMOST_TOKEN, settings), channelId, text);
    }

    /**
     * Читает параметр из переданного снимка. Не обращается к хранилищу повторно, поэтому смена
     * подключения во время запроса не затронет начатую отправку.
     *
     * @param key имя параметра подключения из {@link ChannelKeys}
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @return значение из снимка или пустая строка, если значение отсутствует
     */
    private String value(String key, Map<String, String> settings) {
        String fromForm = settings.get(key);
        return fromForm == null ? "" : fromForm;
    }

    /**
     * Ищет пользователя в Mattermost и запрашивает личный канал с ботом. Повторный запрос пары
     * пользователей возвращает существующий канал.
     *
     * @param field поле поиска Mattermost, {@code email} или {@code username}
     * @param address адрес почты или логин, соответствующий способу поиска
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @return ID канала или пустой {@link Optional} при HTTP 404 на этапе поиска
     * @throws MattermostException если запрос поиска или создания канала завершился ошибкой
     */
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

        // Запрашивает личный канал для пары пользователей. Повторный запрос возвращает существующий
        // канал, поэтому отдельно искать его перед созданием не требуется.
        String body = "[" + JsonUtil.jsonString(botId) + "," + JsonUtil.jsonString(userId) + "]";
        HttpResponse<String> chanResp = post(domain, token, "/api/v4/channels/direct", body);
        requireSuccess(chanResp, "открытие личного канала");

        return Optional.of(extractId(chanResp.body()));
    }

    /**
     * Удаляет привязку после ошибки отправки. При следующем обращении клиент заново найдёт канал для
     * учётной записи, которую могли пересоздать.
     *
     * @param email адрес, использованный при первоначальном поиске личного канала
     * @param settings снимок параметров подключения Mattermost для этой операции
     */
    public void forgetChannel(String email, Map<String, String> settings) {
        channelIds.invalidate(cacheKey("email", email, settings));
    }

    /**
     * Удаляет только привязку, найденную по логину. Кеш поиска по почте имеет отдельный ключ.
     *
     * @param username логин в Mattermost после преобразования для стенда
     * @param settings снимок параметров подключения Mattermost для этой операции
     */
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
     *
     * @param channels массив каналов из ответа Mattermost
     * @return соответствие имён и идентификаторов каналов их ID, пустая строка для неоднозначного
     *     имени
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

    /**
     * Отправляет готовый текст в выбранный канал. При сбое передаёт {@link MattermostException}
     * вызывающему коду для учёта неудачной попытки.
     *
     * @param channelId идентификатор канала Mattermost для публикации
     * @param text текст публикации до ограничения длины
     * @throws MattermostException если запрос не выполнен или сервер отклонил публикацию
     * @throws MattermostException если запрос не выполнен или сервер отклонил публикацию
     */
    public void sendMessage(String channelId, String text) {
        sendMessage(channelId, text, configuration());
    }

    /**
     * Публикует сообщение с теми же параметрами, с которыми определили канал. Не перечитывает
     * подключение во время отправки.
     *
     * @param channelId идентификатор канала Mattermost для публикации
     * @param text текст публикации до ограничения длины
     * @param settings снимок параметров подключения Mattermost для этой операции
     * @throws MattermostException если запрос не выполнен или сервер отклонил публикацию
     */
    public void sendMessage(String channelId, String text, Map<String, String> settings) {
        postMessage(value(ChannelKeys.MATTERMOST_DOMAIN, settings),
                value(ChannelKeys.MATTERMOST_TOKEN, settings), channelId, text);
    }

    /**
     * Ограничивает длину текста и кодирует поля в JSON. Считает публикацию успешной только при ответе
     * HTTP 2xx.
     *
     * @param domain базовый URL сервера Mattermost
     * @param token токен для авторизации запроса к API
     * @param channelId идентификатор канала Mattermost для публикации
     * @param text текст публикации до ограничения длины
     * @throws MattermostException если запрос не выполнен или сервер отклонил публикацию
     */
    private void postMessage(String domain, String token, String channelId, String text) {
        String body = "{\"channel_id\":" + JsonUtil.jsonString(channelId)
                + ",\"message\":" + JsonUtil.jsonString(trimToLimit(text)) + "}";
        requireSuccess(post(domain, token, "/api/v4/posts", body), "отправка сообщения");
        log.debug("Сообщение отправлено в канал {}", channelId);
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
     * Выполняет чтение с токеном бота. Вызывающий метод отдельно трактует HTTP 404 при поиске
     * пользователя.
     *
     * @param domain базовый URL сервера Mattermost
     * @param token токен для авторизации запроса к API
     * @param path путь API с параметрами поиска
     * @return ответ Mattermost до проверки кода HTTP
     * @throws MattermostException если соединение прервано или запрос не выполнен
     */
    private HttpResponse<String> get(String domain, String token, String path) {
        return execute(HttpRequest.newBuilder()
                .uri(URI.create(domain + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .GET().build());
    }

    /**
     * Отправляет JSON от имени бота. Проверку результата выполняет код конкретной операции.
     *
     * @param domain базовый URL сервера Mattermost
     * @param token токен для авторизации запроса к API
     * @param path путь API для создания канала или отправки сообщения
     * @param body тело запроса в формате JSON
     * @return ответ Mattermost с кодом HTTP и телом
     * @throws MattermostException если соединение прервано или запрос не выполнен
     */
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
     *
     * @param req HTTP-запрос к внешнему сервису
     * @return ответ сервера вместе с кодом HTTP, который проверяет вызывающий метод
     * @throws MattermostException если соединение прервано или запрос не выполнен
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

    /**
     * Вычисляет длительность запроса по монотонным часам. Перевод системных часов не влияет на
     * измерение.
     *
     * @param startedAt время начала операции по монотонным часам в наносекундах
     * @return прошедшее время в миллисекундах
     */
    private static long elapsedMs(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    /**
     * Проверяет код HTTP перед разбором ответа. В диагностику передаёт название операции и статус без
     * содержимого ответа.
     *
     * @param resp ответ внешнего сервиса
     * @param operation название операции для журнала ошибок
     * @throws MattermostException если код ответа находится вне диапазона 200–299
     */
    private static void requireSuccess(HttpResponse<String> resp, String operation) {
        int status = resp.statusCode();
        if (status < 200 || status >= 300) {
            log.warn("Mattermost: {}, HTTP {}", operation, status);
            throw new MattermostException("Mattermost API вернул статус " + status);
        }
    }

    /**
     * Извлекает строковый идентификатор из ответа Mattermost. Пустое значение не позволяет адресовать
     * следующий запрос.
     *
     * @param json ответ поиска пользователя или создания личного канала
     * @return непустой идентификатор из корневого поля {@code id}
     * @throws MattermostException если ответ не содержит непустое строковое поле {@code id}
     */
    public static String extractId(String json) {
        try {
            JsonNode root = json == null ? null : MAPPER.readTree(json);
            JsonNode id = root == null ? null : root.get("id");
            if (id != null && id.isTextual() && !id.textValue().isBlank()) {
                return id.textValue();
            }
        } catch (IOException e) {
            // Ответ сервера может содержать данные сообщения. Не включаем его в исключение, которое
            // попадёт в журнал Jira.
        }
        throw new MattermostException("Некорректный ответ Mattermost: ожидается строковое поле 'id'");
    }

    /**
     * Сокращает сообщение с учётом места для многоточия. Если обрезка оставила блок кода открытым,
     * добавляет закрывающие кавычки после сокращённого текста.
     *
     * @param text текст публикации до ограничения длины
     * @return исходный текст, включая {@code null}, или сокращённое сообщение с завершённым блоком
     *     кода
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

    /**
     * Подсчитывает границы блоков кода. Нечётное число указывает на незавершённый блок после
     * сокращения текста.
     *
     * @param text текст публикации до ограничения длины
     * @return число последовательностей из трёх обратных кавычек
     */
    private static int countFences(String text) {
        int count = 0;
        for (int i = text.indexOf("```"); i >= 0; i = text.indexOf("```", i + 3)) {
            count++;
        }
        return count;
    }

    public static class MattermostException extends RuntimeException {
        /**
         * Сохраняет причину ошибки запроса для обработки на уровне канала. В тексте ошибки не следует
         * передавать секреты или тело сообщения.
         *
         * @param message текст сообщения
         */
        public MattermostException(String message) { super(message); }
        /**
         * Сохраняет причину ошибки запроса для обработки на уровне канала. В тексте ошибки не следует
         * передавать секреты или тело сообщения.
         *
         * @param message текст сообщения
         * @param cause исходное исключение для диагностики причины
         */
        public MattermostException(String message, Throwable cause) { super(message, cause); }
    }
}
