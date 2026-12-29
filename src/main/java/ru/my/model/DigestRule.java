package ru.my.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Отдельное правило рассылки в контексте проектов. Если число месяца и день недели равны нулю, запуск ежедневный. */
public final class DigestRule {
    /** У старых правил ID воспроизводится до первого сохранения новой версией. */
    @JsonProperty public String id;
    @JsonProperty public long activeFrom;
    @JsonProperty public String name = "";
    @JsonProperty public boolean enabled;
    @JsonProperty public int day;
    /** День недели по ISO, от 1 (понедельник) до 7 (воскресенье). */
    @JsonProperty public int weekday;
    @JsonProperty public String time = "10:00";
    @JsonProperty public String recipients = "assignee";
    /** Прежний общий флаг используется только до настройки ссылок по источникам. */
    @JsonProperty public boolean portal;
    @JsonProperty public Set<String> portalRecipients;

    public boolean usesPortal(String source) {
        return portalRecipients == null ? portal : portalRecipients.contains(source);
    }

    /** В режиме ИЛИ достаточно одного совпадения. Без условий проходят все задачи выборки. */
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

    /** Дробные значения не должны округляться при чтении JSON. */
    @JsonSetter("dueDays")
    public void setDueDays(double days) {
        dueDays = days == (int) days ? (int) days : 0;
    }

    /** Ограничение относится только к ежедневному расписанию. */
    public boolean skipsWeekend(ZonedDateTime date) {
        return weekdaysOnly && weekday == 0 && day == 0 && date.getDayOfWeek().getValue() > 5;
    }

    @JsonProperty public boolean inactive;
    @JsonProperty public int inactiveHours = 24;
    @JsonProperty public boolean staleStatus;
    @JsonProperty public int statusHours = 24;
    @JsonProperty public boolean missingComment;
    /** Правила без периода сохраняют прежнее окно проверки. */
    @JsonProperty public int commentHours = 24;
    @JsonProperty public Map<String, Set<String>> statuses = Map.of();
    /** Только для совместимости со старыми правилами. Доставка использует PortalService. */
    @JsonProperty public Map<String, String> portalIds = Map.of();
    @JsonProperty public Map<String, String> templates = Map.of();
    /** У старых правил отсутствуют настройки доставки. Для них сохраняется личная рассылка. */
    @JsonProperty public boolean personal = true;
    /** Разрешает публикацию сводок независимо от личной доставки. */
    @JsonProperty public boolean channelsEnabled;
    /** При значении {@code false} плагин берёт каналы каждого проекта из общей карты. */
    @JsonProperty public boolean manualChannels;
    /** Общий список для ручного режима. При переходе на карту список сохраняется. */
    @JsonProperty public List<String> channelNames = List.of();
    /** Шаблон канала допускает обычный текст без переменных. Условия отбора задач действуют всегда. */
    @JsonProperty public String channelTemplate = "{list_of_tasks}";
    @JsonProperty public String subject = "";

    // При прямом PUT Jackson по умолчанию отбрасывает дробную часть при чтении int.
    @JsonSetter("commentHours")
    public void setCommentHours(double hours) {
        commentHours = hours == (int) hours ? (int) hours : 0;
    }

    @JsonSetter("inactiveHours")
    public void setInactiveHours(double hours) {
        inactiveHours = hours == (int) hours ? (int) hours : 0;
    }

    @JsonSetter("statusHours")
    public void setStatusHours(double hours) {
        statusHours = hours == (int) hours ? (int) hours : 0;
    }

    public boolean due(ZonedDateTime now) {
        return enabled && !skipsWeekend(now) && (weekday == 0 || weekday == now.getDayOfWeek().getValue())
                && (day == 0 || day == now.getDayOfMonth())
                && now.toLocalTime().withSecond(0).withNano(0).toString().equals(time);
    }

    /** Проверяет правило до сохранения, в том числе при смене обязательного канала. */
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
            if (manualChannels && !DigestChannels.valid(channelNames)) return "Укажите системные имена или ID каналов";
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

    /** До первого сохранения переводим прежние настройки FS-4 и FS-5 в правила. */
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

    private static String legacyId(String context, String key) {
        return java.util.UUID.nameUUIDFromBytes((context + ":" + key)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private static String migrate(String template) {
        return template.replace("{assignee}", "{recipient}").replace("{assignee.", "{recipient.");
    }
}
