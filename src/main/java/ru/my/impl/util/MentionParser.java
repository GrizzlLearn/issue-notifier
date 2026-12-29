package ru.my.impl.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Достаёт упоминания пользователей из текста Jira.
 * <p>
 * В wiki-разметке Jira Server/DC упоминание хранится как {@code [~username]} —
 * именно в таком виде редактор сохраняет то, что пользователь набрал через «@».
 */
public final class MentionParser {

    private static final Pattern MENTION = Pattern.compile("\\[~([^]\\s]+)]");

    /**
     * Предел числа упоминаний в одном комментарии. Дальше — не уведомление, а
     * рассылка: каждое упоминание превращается в синхронную отправку, а пул
     * обработки событий всего на пару потоков.
     */
    public static final int MAX_MENTIONS = 20;

    private MentionParser() {
    }

    /**
     * Заменяет обозначения упоминаний читаемыми именами только в сообщении. Для выбора адресатов
     * сохраняет исходные логины из комментария.
     *
     * @param text исходный текст сообщения
     * @param lookup поиск отображаемого имени по логину из упоминания
     * @return текст для отображения с именами вместо упоминаний Jira
     */
    public static String displayNames(String text, java.util.function.Function<String, String> lookup) {
        if (text == null) return "";
        java.util.Map<String, String> names = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        return MENTION.matcher(text).replaceAll(match -> {
            String login = match.group(1);
            if (names.size() >= MAX_MENTIONS && !names.containsKey(login)) return "@пользователь";
            String display = names.computeIfAbsent(login, key -> {
                String name = lookup.apply(key);
                return name == null || name.isBlank() ? "пользователь" : name;
            });
            return Matcher.quoteReplacement("@" + display);
        });
    }

    /**
     * Предварительная проверка отвечает только на вопрос о наличии упоминаний. После первого совпадения
     * полный обход текста не нужен.
     *
     * @param text исходный текст сообщения
     * @return {@code true}, если текст содержит хотя бы одно упоминание
     */
    public static boolean hasMention(String text) {
        return text != null && MENTION.matcher(text).find();
    }

    /**
     * Лимит адресатов ограничивает рассылку. Сравнение со всей прежней версией нужно, чтобы старое
     * упоминание за пределами лимита не стало новым после правки.
     *
     * @param before текст комментария до правки
     * @param after текст комментария после правки
     * @return логины, которые появились только в новой редакции, с учётом лимита адресатов
     */
    public static List<String> added(String before, String after) {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Matcher previous = MENTION.matcher(before);
        while (previous.find()) {
            names.add(previous.group(1));
        }
        List<String> added = new ArrayList<>();
        Matcher current = MENTION.matcher(after);
        while (current.find() && added.size() < MAX_MENTIONS) {
            String name = current.group(1);
            if (names.add(name)) added.add(name);
        }
        return added;
    }

    /**
     * @param text текст комментария или описания; может быть null
     * @return имена упомянутых пользователей в порядке появления, без повторов,
     *         не больше {@value #MAX_MENTIONS} — остальные отбрасываются
     */
    public static List<String> parse(String text) {
        List<String> names = new ArrayList<>();
        if (text == null) {
            return names;
        }
        Matcher matcher = MENTION.matcher(text);
        while (matcher.find() && names.size() < MAX_MENTIONS) {
            String name = matcher.group(1);
            if (!names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }
}
