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
    static final int MAX_MENTIONS = 20;

    private MentionParser() {
    }

    /** Для предварительного отбора достаточно первого совпадения. */
    public static boolean hasMention(String text) {
        return text != null && MENTION.matcher(text).find();
    }

    /** Сравниваем со всем исходным текстом, даже если упоминаний было больше лимита. */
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
