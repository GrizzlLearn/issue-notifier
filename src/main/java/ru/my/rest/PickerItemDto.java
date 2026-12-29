package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Разделяет сохраняемое значение и подпись в списке. Два пользователя могут иметь одинаковые имена,
 * поэтому форма передаёт ключ выбранной записи.
 */
public class PickerItemDto {

    // Jackson в Jira не всегда определяет свойства по методам чтения. Явно отмечаем поля через
    // @JsonProperty, чтобы они присутствовали в JSON.
    @JsonProperty
    private String value;
    @JsonProperty
    private String label;

    public PickerItemDto() {}

    /**
     * Разделяет отображаемое имя и сохраняемый ключ. Форма отправляет ключ, даже если у нескольких
     * записей одинаковая подпись.
     *
     * @param value ключ выбранного проекта или пользователя
     * @param label подпись, которую увидит пользователь
     */
    public PickerItemDto(String value, String label) {
        this.value = value;
        this.label = label;
    }

    /**
     * Возвращает ключ выбранного объекта для сохранения в форме.
     *
     * @return ключ выбранного объекта для сохранения в форме
     */
    public String getValue() { return value; }
    /**
     * Задаёт ключ выбранного объекта для сохранения в форме.
     *
     * @param value ключ выбранного проекта или пользователя
     */
    public void setValue(String value) { this.value = value; }

    /**
     * Возвращает подпись элемента в результатах поиска.
     *
     * @return подпись элемента в результатах поиска
     */
    public String getLabel() { return label; }
    /**
     * Задаёт подпись элемента в результатах поиска.
     *
     * @param label подпись элемента в результатах поиска
     */
    public void setLabel(String label) { this.label = label; }
}
