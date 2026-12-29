package ru.my.impl.telegram;

import com.atlassian.jira.issue.Issue;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import ru.my.impl.util.HtmlText;
import ru.my.api.MessageFormatter;
import ru.my.impl.util.ChangeSplitter;
import ru.my.impl.util.TextDiff;
import ru.my.model.DiffResult;
import ru.my.model.NotificationChannel;

import javax.inject.Named;
import java.util.List;

/**
 * Готовит HTML для Telegram. Короткие значения показывает рядом, а длинные сравнивает по строкам в
 * блоке с фиксированной шириной символов. Текст задачи экранирует отдельно от служебных тегов.
 */
@Named
@ExportAsService(MessageFormatter.class)
public class TelegramMessageFormatter implements MessageFormatter {

    static final int DIFF_THRESHOLD = 300;

    /**
     * Преобразует изменения полей в разметку канала. Отдельно обрабатывает короткие значения и
     * многострочные фрагменты.
     *
     * @param issue задача Jira, к которой относится событие
     * @param diff изменения полей на момент события
     * @return готовый текст уведомления о задаче
     */
    @Override
    public String format(Issue issue, DiffResult diff) {
        StringBuilder sb = new StringBuilder();
        sb.append("<b>").append(htmlEsc(issue.getKey())).append("</b> — ")
          .append(htmlEsc(issue.getSummary())).append("\n\n");

        List<DiffResult.FieldChange> shortChanges = ChangeSplitter.shortChanges(diff.getChanges(), DIFF_THRESHOLD);
        List<DiffResult.FieldChange> longChanges = ChangeSplitter.longChanges(diff.getChanges(), DIFF_THRESHOLD);

        for (DiffResult.FieldChange c : shortChanges) {
            sb.append("<b>").append(htmlEsc(c.fieldName())).append(":</b> ");
            if (c.fromValue() != null) {
                sb.append("<s>").append(htmlEsc(c.fromValue())).append("</s> → ");
            }
            sb.append(c.toValue() != null ? htmlEsc(c.toValue()) : "—").append("\n");
        }

        for (DiffResult.FieldChange c : longChanges) {
            sb.append("\n<b>").append(htmlEsc(c.fieldName())).append(":</b>\n<pre>");
            for (TextDiff.Line line : TextDiff.diff(c.fromValue(), c.toValue())) {
                sb.append(htmlEsc(line.marker() + " " + line.text())).append("\n");
            }
            sb.append("</pre>\n");
        }

        return sb.toString();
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

    /**
     * Преобразует текст Jira для вставки между тегами Telegram. Амперсанд заменяется первым, иначе
     * повторное экранирование затронет и созданные здесь ссылки на символы.
     *
     * @param s исходная строка
     * @return текст с экранированными символами разметки или пустая строка для {@code null}
     */
    public static String htmlEsc(String s) {
        return HtmlText.escape(s);
    }
}
