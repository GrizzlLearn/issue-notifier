package ru.my.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ключи настроек и подстановка значений в шаблоны уведомлений о действиях
 * ({@link NotificationAction}).
 * <p>
 * Движка шаблонов нет намеренно: шаблон редактирует администратор, а Velocity
 * или Freemarker в редактируемом тексте — это выполнение кода. Здесь только
 * замена плейсхолдеров из белого списка действия.
 */
public final class ActionTemplates {

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{(author|assignee|reporter|recipient)}\\.?\\{(displayName|email|username)}|\\{([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)?)}");

    /**
     * Объединяет два варианта записи составного поля пользователя.
     *
     * @param matcher текущее совпадение с параметром шаблона
     * @return имя параметра без фигурных скобок
     */
    private static String placeholderName(Matcher matcher) {
        return matcher.group(1) == null ? matcher.group(3) : matcher.group(1) + "." + matcher.group(2);
    }

    private static final String NO_TEXT_SUFFIX = ".notext";

    /**
     * Ключ настройки «уведомлять наблюдателей об изменениях задач». Отсутствие
     * записи означает «не уведомляем»: рассылка по всем изменённым полям слишком
     * шумная, чтобы включаться сама. Ключ положительный (а не {@code watchers.disabled},
     * как было раньше) именно поэтому — дефолт задаётся отсутствием записи в БД.
     * Получателей действий настройка не касается — их задаёт список получателей действия.
     */
    public static final String WATCHERS_ENABLED_KEY = "features.watchers";

    private ActionTemplates() {
    }

    /**
     * Тема письма, если администратор её не задал. Одна на все действия: ключ
     * задачи и заголовок в теме важнее формулировки про само действие, а текст
     * действия виден в теле письма.
     */
    public static final String DEFAULT_EMAIL_SUBJECT = "Jira: {issueKey} — {summary}";

    /**
     * Ключ темы письма, например {@code "action.mention.subject.email"}.
     * Тема есть только у почты: у чатов темы нет, там всё в одном сообщении.
     *
     * @param action действие, для которого формируется уведомление
     * @return ключ темы письма для действия
     */
    public static String subjectKey(NotificationAction action) {
        return "action." + action.key() + ".subject." + NotificationChannel.EMAIL.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Определяет ключ шаблона для сочетания действия и канала. Например, для упоминания в Mattermost
     * используется {@code action.mention.template.mattermost}.
     *
     * @param action действие, для которого формируется уведомление
     * @param channel канал, для которого выполняется операция
     * @return ключ основного шаблона для действия и канала
     */
    public static String templateKey(NotificationAction action, NotificationChannel channel) {
        return "action." + action.key() + ".template." + channel.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Ключ шаблона для случая, когда текст комментария отправлять нельзя,
     * например {@code "action.commentAdded.template.mattermost.notext"}.
     * <p>
     * Отдельный шаблон вместо заглушки вместо {@code {comment}}: текст «Комментарий:»
     * перед пустым местом выглядит сбоем, а формулировка без текста обычно другая.
     *
     * @param action действие, для которого формируется уведомление
     * @param channel канал, для которого выполняется операция
     * @return ключ шаблона без цитаты комментария
     */
    public static String templateKeyNoText(NotificationAction action, NotificationChannel channel) {
        return templateKey(action, channel) + NO_TEXT_SUFFIX;
    }

    /**
     * Возвращает действие, которому принадлежит ключ шаблона — обычного или
     * без текста комментария.
     *
     * @param key ключ настройки шаблона
     * @return действие или {@code null}, если ключ не является ключом шаблона
     */
    public static NotificationAction actionOfTemplateKey(String key) {
        String plain = key.endsWith(NO_TEXT_SUFFIX)
                ? key.substring(0, key.length() - NO_TEXT_SUFFIX.length())
                : key;
        for (NotificationAction action : NotificationAction.values()) {
            if (subjectKey(action).equals(plain)) {
                return action;
            }
            for (NotificationChannel channel : NotificationChannel.values()) {
                if (templateKey(action, channel).equals(plain)) {
                    return action;
                }
            }
        }
        return null;
    }

    /**
     * Подставляет значения в шаблон.
     * <p>
     * Экранируются подставляемые значения, а не сам шаблон: разметку в шаблоне
     * администратор пишет осознанно, а summary или текст комментария могут
     * содержать символы, ломающие разметку канала.
     *
     * @param template шаблон с плейсхолдерами вида {@code {issueKey}}
     * @param values   значения плейсхолдеров (без фигурных скобок)
     * @param channel  канал — определяет правила экранирования
     * @return готовый текст; неизвестные плейсхолдеры остаются в тексте как есть
     */
    public static String render(String template, Map<String, String> values, NotificationChannel channel) {
        return substitute(template, values, value -> escape(value, channel));
    }

    /**
     * То же, но без экранирования: тема письма — обычный текст, и {@code &amp;}
     * в ней выглядел бы опечаткой, а не разметкой.
     *
     * @param template текст шаблона до подстановки параметров
     * @param values значения для подстановки по именам параметров
     * @return текст после подстановки значений без экранирования для разметки канала
     */
    public static String renderPlain(String template, Map<String, String> values) {
        return substitute(template, values, value -> value == null ? "" : value);
    }

    /**
     * Обходит исходный шаблон один раз. Вставленный текст не участвует в дальнейшем поиске
     * параметров.
     *
     * @param template текст шаблона до подстановки параметров
     * @param values значения для подстановки по именам параметров
     * @param prepare преобразование значения перед вставкой в шаблон
     * @return сообщение с подставленными значениями и сохранёнными неизвестными параметрами
     */
    private static String substitute(String template, Map<String, String> values,
                                     UnaryOperator<String> prepare) {
        // Читаем параметры только из исходного шаблона. Если в названии задачи встретится {comment},
        // оставляем его частью названия. Неизвестные параметры сохраняем в тексте.
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder(template.length());
        while (matcher.find()) {
            String name = placeholderName(matcher);
            String replacement = values.containsKey(name)
                    ? prepare.apply(values.get(name))
                    : matcher.group();
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * Проверяет шаблон на плейсхолдеры, которых нет у действия — иначе опечатка
     * вроде {@code {issuekey}} молча уедет в сообщение в сыром виде.
     *
     * @param template текст шаблона до подстановки параметров
     * @param action действие, для которого формируется уведомление
     * @return список неизвестных плейсхолдеров без скобок; пустой — шаблон корректен
     */
    public static List<String> unknownPlaceholders(String template, NotificationAction action) {
        List<String> unknown = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) {
            String name = placeholderName(matcher);
            if (!action.placeholders().contains(name) && !unknown.contains(name)) {
                unknown.add(name);
            }
        }
        return unknown;
    }

    /**
     * Экранирует значения для разметки выбранного канала. В HTML письма и Telegram защищает специальные
     * символы. В Mattermost обрабатывает последовательности, которые могут закрыть блок кода.
     *
     * @param value значение параметра из задачи до экранирования
     * @param channel канал, для которого выполняется операция
     * @return значение, подготовленное для разметки указанного канала
     */
    private static String escape(String value, NotificationChannel channel) {
        if (value == null) {
            return "";
        }
        if (channel == NotificationChannel.TELEGRAM || channel == NotificationChannel.EMAIL) {
            return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
        if (channel == NotificationChannel.MATTERMOST) {
            return breakCodeFence(value);
        }
        return value;
    }

    /**
     * Разрывает последовательности обратных кавычек символом нулевой ширины. Иначе текст задачи может
     * закрыть блок кода и превратить оставшуюся часть сообщения в активную разметку Mattermost.
     *
     * @param value значение параметра из задачи до экранирования
     * @return текст без последовательностей, способных завершить блок кода
     */
    public static String breakCodeFence(String value) {
        // Разрываем все перекрывающиеся тройки обратных кавычек символом нулевой ширины. Одна замена в
        // последовательности из четырёх кавычек может оставить ещё три и закрыть блок кода.
        return value == null ? "" : value.replaceAll("`(?=``)", "`\u200B");
    }
}
