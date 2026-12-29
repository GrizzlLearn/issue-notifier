package ru.my.impl.telegram;

import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.NotificationSender;
import ru.my.api.UserSettingsService;
import ru.my.model.NotificationChannel;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.Map;

/**
 * Доставляет сообщение в личный чат пользователя. Для обычной отправки нужен номер чата из профиля.
 * При проверке администратор может указать номер напрямую без изменения профиля.
 */
@Named
@ExportAsService(NotificationSender.class)
public class TelegramNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotificationSender.class);

    private final TelegramClient client;
    private final UserSettingsService userSettingsService;

    /**
     * Соединяет клиент Bot API с профилями Jira. Номер для обычной отправки определяется по
     * фактическому получателю.
     *
     * @param client клиент внешнего сервиса для поиска адресата и отправки
     * @param userSettingsService служба чтения личных настроек получателей
     */
    @Inject
    public TelegramNotificationSender(TelegramClient client, UserSettingsService userSettingsService) {
        this.client = client;
        this.userSettingsService = userSettingsService;
    }

    /**
     * Доставляет готовое уведомление по настройкам адресата. Ошибку передаёт вызывающему коду для
     * учёта результата этого канала.
     *
     * @param recipient фактический получатель сообщения
     * @param message текст сообщения
     */
    @Override
    public void send(ApplicationUser recipient, String message) {
        String chatId = chatId(recipient);
        log.debug("Telegram: уведомление для {} → чат {} ({} символов)",
                recipient.getName(), chatId, message.length());
        client.sendMessage(chatId, message);
    }

    /**
     * Отправляет пробное сообщение с параметрами открытой формы. Проверка не изменяет настройки
     * получателя.
     *
     * @param recipient фактический получатель сообщения
     * @param message текст сообщения
     * @param settings общие настройки плагина
     */
    @Override
    public void sendTest(ApplicationUser recipient, String message, Map<String, String> settings) {
        String chatId = chatId(recipient);
        log.debug("Telegram: проверочное сообщение для {} → чат {}", recipient.getName(), chatId);
        client.sendMessage(chatId, message, settings);
    }

    /**
     * Проверяет доставку по указанному адресу без записи в профиль Jira.
     *
     * @param chatId числовой идентификатор чата Telegram
     * @param message текст сообщения
     * @param settings общие настройки плагина
     */
    @Override
    public void sendTestTo(String chatId, String message, Map<String, String> settings) {
        if (chatId == null || !chatId.matches("-?\\d{1,20}")) {
            throw new UnsupportedOperationException("Для проверки Telegram требуется числовой Chat ID");
        }
        client.sendMessage(chatId, message, settings);
    }

    /**
     * Chat ID пользователь указывает в своих настройках сам — бот не может начать
     * переписку первым. Без него отправлять некуда.
     *
     * @param recipient фактический получатель сообщения
     * @return номер чата из личных настроек пользователя
     * @throws MissingChatId если в профиле не задан номер чата
     */
    private String chatId(ApplicationUser recipient) {
        String chatId = userSettingsService.getSettings(recipient).getTelegramChatId();
        if (chatId == null || chatId.isBlank()) {
            throw new MissingChatId("У " + recipient.getDisplayName()
                    + " не указан Telegram Chat ID в настройках уведомлений");
        }
        return chatId.trim();
    }

    /**
     * Повтор с тем же профилем приведёт к той же ошибке. Сначала получателю нужно исправить параметры
     * Telegram.
     */
    public static final class MissingChatId extends IllegalStateException {
        /**
         * Обозначает отсутствие номера чата. Очередь отличает такую ошибку профиля от временной
         * ошибки связи.
         *
         * @param message текст сообщения
         */
        public MissingChatId(String message) { super(message); }
    }

    /**
     * Позволяет выбрать этот компонент при подготовке или отправке сообщения.
     *
     * @return канал, который обслуживает компонент
     */
    @Override
    public NotificationChannel channel() {
        return NotificationChannel.TELEGRAM;
    }
}
