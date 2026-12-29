package ru.my.model;

/**
 * Указывает, что очередь не может прочитать сохранённые данные. Повтор с той же записью не восстановит
 * её формат.
 */
public class CorruptQueuedDataException extends IllegalArgumentException {
    /**
     * Обозначает повреждение сохранённых данных. Очередь помещает такую запись в карантин без
     * повторной рассылки.
     *
     * @param message текст сообщения
     * @param cause исходное исключение для диагностики причины
     */
    public CorruptQueuedDataException(String message, Throwable cause) { super(message, cause); }
}
