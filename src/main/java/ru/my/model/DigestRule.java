package ru.my.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Задаёт расписание и условия отбора для одной рассылки в контексте. Если день недели и число месяца
 * равны нулю, правило действует ежедневно.
 */
public final class DigestRule {
    /**
     * Связывает правило с историей запусков. Для старого формата плагин вычисляет стабильный
     * идентификатор до первого сохранения.
     */
    @JsonProperty public String id;
    @JsonProperty public long activeFrom;
    @JsonProperty public String name = "";
    @JsonProperty public boolean enabled;
    @JsonProperty public int day;
    /**
     * Использует нумерацию ISO от 1 для понедельника до 7 для воскресенья. Ноль означает, что день
     * недели не задан.
     */
    @JsonProperty public int weekday;
    @JsonProperty public String time = "10:00";
    @JsonProperty public String recipients = "assignee";
    /**
     * Сохраняет прежний выбор ссылки для всех адресатов. После настройки отдельных источников
     * получателей приоритет получает их список.
     */
    @JsonProperty public boolean portal;
    @JsonProperty public Set<String> portalRecipients;

    /**
     * Проверяет выбор ссылки по источнику адресата. При отсутствии нового списка использует прежний
     * общий признак.
     *
     * @param source источник адресата в правиле рассылки
     * @return {@code true}, если для источника предпочтительна ссылка на портал
     */
    public boolean usesPortal(String source) {
        return portalRecipients == null ? portal : portalRecipients.contains(source);
    }

    /**
     * Разрешает отбор по любому из выбранных условий. Если список условий пуст, дополнительная проверка
     * не исключает задачи.
     */
    @JsonProperty public boolean matchAny;
    @JsonProperty public boolean unassigned;
    @JsonProperty public boolean noDueDate;
    @JsonProperty public boolean overdue;
    @JsonProperty public boolean dueToday;
    @JsonProperty public boolean dueSoon;
    @JsonProperty public int dueDays = 3;
    @JsonProperty public boolean weekdaysOnly;
    public static final String DEFAULT_ROW = "{key} {summary} — {url}";
    @JsonProperty public String rowTemplate = DEFAULT_ROW;

    /**
     * Принимает число без предварительного округления. Дробное значение заменяет нулём, чтобы проверка
     * периода обнаружила ошибку.
     *
     * @param days число дней до срока исполнения из запроса
     */
    @JsonSetter("dueDays")
    public void setDueDays(double days) {
        dueDays = days == (int) days ? (int) days : 0;
    }

    /**
     * Пропускает субботу и воскресенье только в ежедневном расписании. Явно выбранная дата месяца или
     * день недели сохраняет приоритет.
     *
     * @param date локальная дата и время в часовом поясе Jira
     * @return {@code true}, если ежедневную рассылку нужно пропустить в этот выходной
     */
    public boolean skipsWeekend(ZonedDateTime date) {
        return weekdaysOnly && weekday == 0 && day == 0 && date.getDayOfWeek().getValue() > 5;
    }

    @JsonProperty public boolean inactive;
    @JsonProperty public int inactiveHours = 24;
    @JsonProperty public boolean staleStatus;
    @JsonProperty public int statusHours = 24;
    @JsonProperty public boolean missingComment;
    /**
     * Задаёт период поиска комментария исполнителя. Старые правила без этого поля по-прежнему проверяют
     * последние 24 часа.
     */
    @JsonProperty public int commentHours = 24;
    @JsonProperty public Map<String, Set<String>> statuses = Map.of();
    /**
     * Сохраняет совместимость с прежним форматом правил. При отправке плагин получает сведения о портале
     * через PortalService.
     */
    @JsonProperty public Map<String, String> portalIds = Map.of();
    @JsonProperty public Map<String, String> templates = Map.of();
    /**
     * Включает личную доставку по умолчанию. Так правила, сохранённые до появления публикаций в каналы,
     * продолжают работать.
     */
    @JsonProperty public boolean personal = true;
    /**
     * Управляет публикацией в Mattermost отдельно от личной доставки. Оба способа можно включить
     * одновременно.
     */
    @JsonProperty public boolean channelsEnabled;
    /**
     * Выбирает единый список каналов для правила. При {@code false} каждый проект использует свои каналы
     * из общей карты.
     */
    @JsonProperty public boolean manualChannels;
    /**
     * Хранит ручной список даже при работе по карте проектов. При возврате в ручной режим повторно
     * вводить каналы не нужно.
     */
    @JsonProperty public List<String> channelNames = List.of();
    /**
     * Определяет текст публикации в канале. Даже если шаблон не выводит список задач, правило
     * по-прежнему проверяет условия отбора.
     */
    @JsonProperty public String channelTemplate = "{list_of_tasks}";
    @JsonProperty public String subject = "";

    // При чтении целого числа Jackson может отбросить дробную часть. Принимаем исходное число, чтобы
    // обнаружить недопустимый период и при прямом запросе PUT.
    /**
     * Принимает период поиска комментария без автоматического округления. Дробное число не должно
     * пройти проверку целого периода.
     *
     * @param hours длительность проверяемого периода в часах
     */
    @JsonSetter("commentHours")
    public void setCommentHours(double hours) {
        commentHours = hours == (int) hours ? (int) hours : 0;
    }

    /**
     * Сохраняет отдельный период без обновлений. Проверка дробной части предотвращает неявное
     * сокращение интервала.
     *
     * @param hours длительность проверяемого периода в часах
     */
    @JsonSetter("inactiveHours")
    public void setInactiveHours(double hours) {
        inactiveHours = hours == (int) hours ? (int) hours : 0;
    }

    /**
     * Сохраняет период без перехода между статусами независимо от последнего обновления поля.
     *
     * @param hours длительность проверяемого периода в часах
     */
    @JsonSetter("statusHours")
    public void setStatusHours(double hours) {
        statusHours = hours == (int) hours ? (int) hours : 0;
    }

    /**
     * Проверяет локальную дату и время по расписанию правила. Для ежемесячного запуска отсутствие
     * выбранного числа в текущем месяце означает пропуск, без переноса на последний день.
     *
     * @param now проверяемая минута в часовом поясе Jira
     * @return {@code true}, если указанная минута соответствует расписанию
     */
    public boolean due(ZonedDateTime now) {
        return enabled && !skipsWeekend(now) && (weekday == 0 || weekday == now.getDayOfWeek().getValue())
                && (day == 0 || day == now.getDayOfMonth())
                && now.toLocalTime().withSecond(0).withNano(0).toString().equals(time);
    }

    /**
     * Проверяет правило с учётом обязательного канала. Смена этого канала может сделать ранее
     * сохранённую конфигурацию недопустимой.
     *
     * @param required обязательный канал доставки или {@code null}, если он не задан
     * @return описание первой ошибки или {@code null} для допустимого правила
     */
    public String error(NotificationChannel required) {
        if (name == null || name.isBlank()) return "Укажите название рассылки";
        if (dueDays < 1) return "Укажите положительное целое число дней";
        if (!matchAny && ((noDueDate && (overdue || dueToday || dueSoon)) || (overdue && (dueToday || dueSoon))))
            return "Для несовместимых условий срока исполнения выберите ИЛИ";
        if (rowTemplate == null || rowTemplate.isBlank() || rowTemplate.matches("(?s).*\\R.*")
                || rowTemplate.replaceAll("\\{(key|url|summary|status|assignee|reporter|priority|project|duedate|updated|days_in_status)}", "")
                .matches(".*[{}].*")) return "Проверьте переменные шаблона строки задачи";
        if (commentHours < 1) return "Укажите положительное целое число часов для проверки комментариев";
        if (inactiveHours < 1 || statusHours < 1) return "Укажите положительное целое число часов для проверки движения задач";
        if (!matchAny && unassigned && missingComment)
            return "Для условий без исполнителя и без комментария исполнителя выберите ИЛИ";
        if (weekday < 0 || weekday > 7 || (weekday != 0 && day != 0))
            return "Выберите либо день недели, либо число месяца";
        if (day < 0 || day > 31 || time == null || !time.matches("([01][0-9]|2[0-3]):[0-5][0-9]"))
            return "Проверьте число месяца и время";
        if (statuses == null || templates == null || subject == null)
            return "Не заданы параметры рассылки";
        if (enabled && !personal && !channelsEnabled) return "Выберите способ доставки";
        if (channelNames == null || channelTemplate == null) return "Проверьте настройки каналов";
        if (channelsEnabled) {
            if (manualChannels && DigestChannels.invalid(channelNames)) return "Укажите системные имена или ID каналов";
            if (channelTemplate.isBlank()) return "Заполните шаблон сообщения в каналы Mattermost";
            if (channelTemplate.replace("{list_of_tasks}", "").replace("{digest}", "").matches("(?s).*\\{[^{}]+}.*"))
                return "В шаблоне канала допустимы только переменные {digest} и {list_of_tasks}";
        }
        if (enabled && personal && (recipients == null || !recipients.matches("(assignee|reporter|creator|watchers|customfield_[0-9]+)(,(assignee|reporter|creator|watchers|customfield_[0-9]+))*")))
            return "Выберите получателей";
        boolean selected = false;
        for (var entry : statuses.entrySet()) {
            var ids = entry.getValue();
            if (ids == null || ids.isEmpty()) continue;
            selected = true;
            if (ids.stream().anyMatch(id -> id == null || !id.matches("[0-9]+"))) return "Некорректный ID статуса";
        }
        if (enabled && !selected) return "Выберите проекты и статусы";
        if (enabled && personal && required == null) return "Выберите обязательный канал";
        if (subject.contains("{list_of_tasks}") || !ActionTemplates.unknownPlaceholders(subject, NotificationAction.MONTHLY_SUMMARY).isEmpty())
            return "Проверьте переменные темы письма";
        for (var channel : NotificationChannel.actionChannels()) {
            String body = templates.get(channel.name());
            if (body == null || body.isBlank()) {
                if (enabled && personal && channel == required) return "Заполните шаблон " + channel;
                continue;
            }
            if (!body.contains("{list_of_tasks}") || !ActionTemplates.unknownPlaceholders(body, NotificationAction.MONTHLY_SUMMARY).isEmpty())
                return "Проверьте переменные шаблона " + channel + " и наличие {list_of_tasks}";
        }
        return null;
    }

    /**
     * Читает старые настройки FS-4 и FS-5 как правила рассылки. Это позволяет выполнять их до первого
     * сохранения в новом формате.
     *
     * @param context настройки контекста, для которого загружаются правила
     * @param active проверка доступности прежнего действия при переносе правил
     * @return правила текущего формата или восстановленные правила прежней версии
     */
    public static List<DigestRule> rules(ProjectContext context, Predicate<NotificationAction> active) {
        List<DigestRule> result = new ArrayList<>(context.digests());
        for (int i = 0; i < result.size(); i++) {
            var rule = result.get(i);
            if (rule.id == null || rule.id.isBlank()) rule.id = legacyId(context.id(), "index-" + i);
        }
        for (var action : List.of(NotificationAction.DAILY_REMINDER, NotificationAction.MONTHLY_SUMMARY)) {
            var old = context.action(action);
            if (old == null) continue;
            var rule = new DigestRule();
            rule.id = legacyId(context.id(), action.key());
            rule.name = action.title();
            rule.enabled = old.isEnabled() && active.test(action);
            rule.missingComment = action == NotificationAction.DAILY_REMINDER;
            rule.portal = !rule.missingComment;
            rule.day = rule.portal ? 1 : 0;
            rule.recipients = rule.portal ? "reporter" : "assignee";
            rule.statuses = old.statuses();
            rule.portalIds = old.portalIds();
            rule.templates = new java.util.LinkedHashMap<>();
            for (var channel : NotificationChannel.actionChannels()) {
                rule.templates.put(channel.name(), migrate(context.template(ActionTemplates.templateKey(action, channel), k -> "")));
            }
            rule.subject = migrate(context.template(ActionTemplates.subjectKey(action), k -> ""));
            result.add(rule);
        }
        return result;
    }

    /**
     * Вычисляет устойчивый идентификатор до первого сохранения правила нового формата.
     *
     * @param context идентификатор контекста прежнего формата
     * @param key ключ прежнего действия рассылки
     * @return идентификатор, зависящий от контекста и прежнего действия
     */
    private static String legacyId(String context, String key) {
        return java.util.UUID.nameUUIDFromBytes((context + ":" + key)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    /**
     * Переносит текст прежней рассылки в формат текущего правила.
     *
     * @param template текст шаблона до подстановки параметров
     * @return шаблон с параметрами нового формата
     */
    private static String migrate(String template) {
        return template.replace("{assignee}", "{recipient}").replace("{assignee.", "{recipient.");
    }
}
