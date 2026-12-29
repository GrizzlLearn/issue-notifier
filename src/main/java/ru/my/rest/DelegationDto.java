package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Передаёт список делегатов и общую дату окончания. Поле {@code activeUntil} содержит дату в формате ISO
 * {@code YYYY-MM-DD} или {@code null} для бессрочного делегирования.
 */
public class DelegationDto {

    // Jackson в Jira не всегда определяет свойства по методам чтения. Явно отмечаем поля через
    // @JsonProperty, чтобы они присутствовали в JSON.
    @JsonProperty
    private List<String> toUserKeys;
    @JsonProperty
    private String activeUntil;

    @JsonProperty
    private boolean enabled = true;

    /**
     * Представляет общее отключение делегирования без передачи списка коллег в форму.
     *
     * @return параметры с выключенным признаком доступности
     */
    public static DelegationDto disabled() {
        DelegationDto dto = new DelegationDto(List.of(), null);
        dto.enabled = false;
        return dto;
    }

    /**
     * Возвращает признак доступности делегирования для пользователя.
     *
     * @return признак доступности делегирования для пользователя
     */
    public boolean isEnabled() { return enabled; }

    public DelegationDto() {}

    /**
     * Передаёт список делегатов с единым сроком. Пустая дата разрешает бессрочное делегирование.
     *
     * @param toUserKeys ключи выбранных делегатов
     * @param activeUntil последний день делегирования или {@code null} для бессрочного правила
     */
    public DelegationDto(List<String> toUserKeys, String activeUntil) {
        this.toUserKeys = toUserKeys != null ? List.copyOf(toUserKeys) : List.of();
        this.activeUntil = activeUntil;
    }

    /**
     * Возвращает ключи выбранных делегатов.
     *
     * @return ключи выбранных делегатов
     */
    public List<String> getToUserKeys() { return toUserKeys; }
    /**
     * Задаёт ключи выбранных делегатов.
     *
     * @param toUserKeys ключи выбранных делегатов
     */
    @JsonProperty("toUserKeys")
    public void setToUserKeys(List<String> toUserKeys) { this.toUserKeys = toUserKeys; }

    /**
     * Возвращает срок делегирования или {@code null} для бессрочного правила.
     *
     * @return срок делегирования или {@code null} для бессрочного правила
     */
    public String getActiveUntil() { return activeUntil; }
    /**
     * Задаёт срок делегирования или {@code null} для бессрочного правила.
     *
     * @param activeUntil срок делегирования или {@code null} для бессрочного правила
     */
    public void setActiveUntil(String activeUntil) { this.activeUntil = activeUntil; }
}
