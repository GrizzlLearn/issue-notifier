package ru.my.impl.email;

import com.atlassian.jira.issue.Issue;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import ru.my.impl.util.HtmlText;
import ru.my.api.MessageFormatter;
import ru.my.model.DiffResult;
import ru.my.model.NotificationChannel;

import ru.my.impl.util.TextLimit;
import ru.my.impl.util.TextDiff;
import javax.inject.Inject;
import javax.inject.Named;
import java.util.List;

/**
 * Готовит HTML-письмо об изменениях полей. Ссылка в заголовке ведёт к задаче, а оформление строк
 * позволяет отличить прежнее значение от нового без перехода в Jira.
 */
@Named
@ExportAsService(MessageFormatter.class)
public class EmailMessageFormatter implements MessageFormatter {

    private final ApplicationProperties applicationProperties;

    /**
     * Подключает настройки адреса Jira. Они нужны для ссылки на задачу в готовом уведомлении.
     *
     * @param applicationProperties параметры Jira для построения ссылок на задачи
     */
    @Inject
    public EmailMessageFormatter(@ComponentImport ApplicationProperties applicationProperties) {
        this.applicationProperties = applicationProperties;
    }

    /**
     * Определяет формат по суммарной длине старого и нового значений. Для длинного текста построчное
     * сравнение помогает найти изменённый фрагмент.
     */
    static final int DIFF_THRESHOLD = 300;

    /**
     * Пределы на одно поле: правка большого описания иначе уходит письмом
     * в несколько сотен килобайт каждому получателю через почтовую очередь Jira.
     * Остальное всё равно смотрят в задаче — в письме на неё есть ссылка.
     */
    static final int MAX_CELL = 2_000;
    static final int MAX_DIFF_LINES = 200;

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
        // Добавляем ссылку в заголовок письма. Получатель сможет открыть задачу из почтового клиента без
        // поиска по ключу.
        String issueUrl = applicationProperties.getBaseUrl(UrlMode.CANONICAL) + "/browse/" + issue.getKey();
        StringBuilder sb = new StringBuilder(512);
        sb.append("<html><body style=\"font-family:Arial,sans-serif;font-size:14px;\">")
          .append("<p><a href=\"").append(HtmlText.escape(issueUrl)).append("\"><strong>")
          .append(HtmlText.escape(issue.getKey())).append("</strong></a>")
          .append(" — ").append(HtmlText.escape(issue.getSummary())).append("</p>")
          .append("<table border=\"1\" cellpadding=\"6\" cellspacing=\"0\" style=\"border-collapse:collapse;\">")
          .append("<tr style=\"background:#f5f5f5;\"><th>Поле</th><th>Было</th><th>Стало</th></tr>");

        for (DiffResult.FieldChange c : diff.getChanges()) {
            String from = c.fromValue() != null ? c.fromValue() : "";
            String to   = c.toValue()   != null ? c.toValue()   : "";

            if (from.length() + to.length() > DIFF_THRESHOLD) {
                appendDiffRow(sb, c.fieldName(), from, to);
            } else {
                appendSimpleRow(sb, c.fieldName(), from, to);
            }
        }

        sb.append("</table></body></html>");
        return sb.toString();
    }

    /**
     * Позволяет выбрать этот компонент при подготовке или отправке сообщения.
     *
     * @return канал, который обслуживает компонент
     */
    @Override
    public NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }

    /**
     * Добавляет в письмо строку с обеими версиями короткого значения поля. Данные задачи экранируются
     * при вставке в HTML.
     *
     * @param sb буфер формируемого HTML-письма
     * @param field название поля задачи для заголовка строки
     * @param from исходное значение поля или {@code null}, если поле было пустым
     * @param to новое значение поля или {@code null} после очистки
     */
    private static void appendSimpleRow(StringBuilder sb, String field, String from, String to) {
        sb.append("<tr>")
          .append("<td>").append(HtmlText.escape(field)).append("</td>")
          .append("<td>").append(HtmlText.escape(trim(from))).append("</td>")
          .append("<td>").append(HtmlText.escape(trim(to))).append("</td>")
          .append("</tr>");
    }

    /**
     * Ограничивает размер текста в ячейке письма. Длинное значение не должно занимать всё сообщение.
     *
     * @param value текст для ячейки письма
     * @return текст для отображения в ячейке
     */
    private static String trim(String value) {
        return value.length() <= MAX_CELL ? value : TextLimit.cut(value, MAX_CELL) + "…";
    }

    /**
     * Добавляет построчное сравнение и оформляет добавления и удаления разными цветами.
     *
     * @param sb буфер формируемого HTML-письма
     * @param field название поля задачи для заголовка строки
     * @param from исходное значение поля или {@code null}, если поле было пустым
     * @param to новое значение поля или {@code null} после очистки
     */
    private static void appendDiffRow(StringBuilder sb, String field, String from, String to) {
        List<TextDiff.Line> lines = TextDiff.diff(from, to);

        sb.append("<tr>")
          .append("<td valign=\"top\">").append(HtmlText.escape(field)).append("</td>")
          .append("<td colspan=\"2\">")
          .append("<pre style=\"font-size:12px;background:#f8f8f8;padding:8px;")
          .append("white-space:pre-wrap;margin:0;\">");

        int shown = 0;
        for (TextDiff.Line line : lines) {
            if (shown++ == MAX_DIFF_LINES) {
                sb.append("… ещё ").append(lines.size() - MAX_DIFF_LINES)
                  .append(" строк — смотрите задачу\n");
                break;
            }
            switch (line.marker()) {
                case '-' -> sb.append("<span style=\"color:#c00\">- ").append(HtmlText.escape(trim(line.text()))).append("</span>\n");
                case '+' -> sb.append("<span style=\"color:#060\">+ ").append(HtmlText.escape(trim(line.text()))).append("</span>\n");
                default  -> sb.append("  ").append(HtmlText.escape(trim(line.text()))).append("\n");
            }
        }

        sb.append("</pre></td></tr>");
    }
}
