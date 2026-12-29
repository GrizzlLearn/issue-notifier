package ru.my.impl.mattermost;

import com.atlassian.jira.issue.Issue;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import ru.my.api.MessageFormatter;
import ru.my.model.DiffResult;
import ru.my.model.ActionTemplates;
import ru.my.model.NotificationChannel;

import ru.my.impl.util.ChangeSplitter;
import ru.my.impl.util.TextDiff;
import javax.inject.Inject;
import javax.inject.Named;
import java.util.List;

/**
 * Готовит описание изменений в Markdown. Короткие значения помещаются в таблицу, а для длинных
 * текстов получатель видит добавленные и удалённые строки в отдельном блоке.
 */
@Named
@ExportAsService(MessageFormatter.class)
public class MattermostMessageFormatter implements MessageFormatter {

    static final int DIFF_THRESHOLD = 300;

    private final ApplicationProperties applicationProperties;

    /**
     * Подключает настройки адреса Jira. Они нужны для ссылки на задачу в готовом уведомлении.
     *
     * @param applicationProperties параметры Jira для построения ссылок на задачи
     */
    @Inject
    public MattermostMessageFormatter(@ComponentImport ApplicationProperties applicationProperties) {
        this.applicationProperties = applicationProperties;
    }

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
        String issueUrl = applicationProperties.getBaseUrl(UrlMode.CANONICAL) + "/browse/" + issue.getKey();
        sb.append("В задаче **[").append(mdEsc(issue.getKey())).append("](").append(issueUrl).append(")** — ")
          .append(mdEsc(issue.getSummary())).append(" произошли следующие изменения:\n\n");

        List<DiffResult.FieldChange> shortChanges = ChangeSplitter.shortChanges(diff.getChanges(), DIFF_THRESHOLD);
        List<DiffResult.FieldChange> longChanges = ChangeSplitter.longChanges(diff.getChanges(), DIFF_THRESHOLD);

        if (!shortChanges.isEmpty()) {
            sb.append("| Поле | Было | Стало |\n|------|------|-------|\n");
            for (DiffResult.FieldChange c : shortChanges) {
                sb.append("| ").append(mdEsc(c.fieldName()))
                  .append(" | ").append(mdEsc(c.fromValue()))
                  .append(" | ").append(mdEsc(c.toValue()))
                  .append(" |\n");
            }
        }

        // Внутри блока diff символы разметки выводятся буквально. Разрываем последовательности обратных
        // кавычек, иначе текст задачи может закрыть блок и превратить оставшийся текст в ссылку или
        // изображение.
        for (DiffResult.FieldChange c : longChanges) {
            sb.append("\n**").append(mdEsc(c.fieldName())).append(":**\n```diff\n");
            for (TextDiff.Line line : TextDiff.diff(c.fromValue(), c.toValue())) {
                sb.append(line.marker()).append(' ')
                  .append(ActionTemplates.breakCodeFence(line.text())).append('\n');
            }
            sb.append("```\n");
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
        return NotificationChannel.MATTERMOST;
    }

    /**
     * Экранирует то, что ломает вёрстку Mattermost: {@code |} рвёт строку таблицы,
     * а квадратные скобки в заголовке задачи превращаются в ссылку-обрубок рядом
     * с настоящей ссылкой на задачу.
     *
     * @param s исходная строка
     * @return текст поля для вставки в разметку Mattermost
     */
    private static String mdEsc(String s) {
        if (s == null) return "";
        return s.replace("|", "\\|")
                .replace("[", "\\[")
                .replace("]", "\\]")
                .replace("\n", " ")
                .replace("\r", "");
    }
}
