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
            "\\{(author|assignee|recipient)}\\.?\\{(displayName|email|username)}|\\{([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)?)}");

    private static String placeholderName(Matcher matcher) {
        return matcher.group(1) == null ? matcher.group(3) : matcher.group(1) + "." + matcher.group(2);
    }

    private static final String NO_TEXT_SUFFIX = ".notext";

    /**
     * Ключ настройки «не отправлять текст комментария» — общий для всех действий
     * с плейсхолдером {@code {comment}}. Хранится инвертированным: отсутствие
     * записи означает «текст отправляем», как плагин вёл себя раньше.
     */
    public static final String HIDE_COMMENT_TEXT_KEY = "comment.hideText";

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
     */
    public static String subjectKey(NotificationAction action) {
        return "action." + action.key() + ".subject." + NotificationChannel.EMAIL.name().toLowerCase(Locale.ROOT);
    }

    /** Ключ шаблона канала, например {@code "action.mention.template.mattermost"}. */
    public static String templateKey(NotificationAction action, NotificationChannel channel) {
        return "action." + action.key() + ".template." + channel.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Ключ шаблона для случая, когда текст комментария отправлять нельзя,
     * например {@code "action.commentAdded.template.mattermost.notext"}.
     * <p>
     * Отдельный шаблон вместо заглушки вместо {@code {comment}}: текст «Комментарий:»
     * перед пустым местом выглядит сбоем, а формулировка без текста обычно другая.
     */
    public static String templateKeyNoText(NotificationAction action, NotificationChannel channel) {
        return templateKey(action, channel) + NO_TEXT_SUFFIX;
    }

    /**
     * Возвращает действие, которому принадлежит ключ шаблона — обычного или
     * без текста комментария.
     *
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
     */
    public static String renderPlain(String template, Map<String, String> values) {
        return substitute(template, values, value -> value == null ? "" : value);
    }

    private static String substitute(String template, Map<String, String> values,
                                     UnaryOperator<String> prepare) {
        // один проход по шаблону, а не замена значений по очереди: иначе значение,
        // внутри которого оказался текст вида {comment} (например, в summary),
        // подменялось бы следующей итерацией уже как плейсхолдер
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder(template.length());
        while (matcher.find()) {
            String name = placeholderName(matcher);
            String replacement = values.containsKey(name)
                    ? prepare.apply(values.get(name))
                    : matcher.group();   // неизвестный плейсхолдер остаётся в тексте как есть
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * Проверяет шаблон на плейсхолдеры, которых нет у действия — иначе опечатка
     * вроде {@code {issuekey}} молча уедет в сообщение в сыром виде.
     *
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
     * Telegram и письмо — разметка HTML, поэтому спецсимволы в значениях экранируются.
     * Для Mattermost экранируется только забор блока кода: остальные
     * markdown-спецсимволы в свободном тексте безвредны, а обратные слэши были бы
     * видны получателю.
     * <p>
     * Тело письма администратор пишет разметкой сам, поэтому экранируются только
     * подставляемые значения: заголовок задачи с {@code <b>} не должен стать
     * разметкой в письме.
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
     * Нейтрализует забор блока кода Mattermost. Три обратные кавычки в значении
     * закрывают блок ```` ```diff ````, который ставит форматтер или шаблон, и дальше
     * текст задачи рендерится как разметка — вплоть до картинки с внешнего хоста
     * в личном сообщении получателя.
     * <p>
     * ponytail: между кавычками вставляется символ нулевой ширины — получатель
     * видит тот же текст, а забором эта последовательность быть перестаёт.
     */
    public static String breakCodeFence(String value) {
        // символ нулевой ширины ставится после каждой кавычки, у которой следом ещё
        // две: простой replace("```", …) на четырёх кавычках оставлял три подряд
        // в хвосте, то есть забор по-прежнему закрывался
        return value == null ? "" : value.replaceAll("`(?=``)", "`\u200B");
    }
}
