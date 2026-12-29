package ru.my.model;

/**
 * Ограничения комментария, из-за которого рассылается уведомление.
 * <p>
 * Раньше решение «кому можно рассказать» принималось один раз на всё событие:
 * текст вырезался у всех получателей сразу, а сам список получателей проверялся
 * только на право видеть проект. Ограничение комментария по группе или роли
 * проверяется на каждом получателе, поэтому его нужно донести до рассылки —
 * этот объект и есть тот донос.
 *
 * @see ru.my.impl.CommentVisibility
 */
public final class CommentScope {

    /**
     * Обозначает событие без комментария. В этом случае проверка видимости комментария не требуется.
     */
    public static final CommentScope NONE = new CommentScope(null, false);

    private final Long commentId;
    private final boolean serviceDeskInternal;

    private final String eventBody;

    /**
     * Связывает уведомление с исходным комментарием. Сервис повторно проверяет его доступность перед
     * доставкой.
     *
     * @param commentId идентификатор комментария или {@code null} для события без комментария
     * @param serviceDeskInternal признак внутренней заметки Service Desk
     */
    public CommentScope(Long commentId, boolean serviceDeskInternal) {
        this(commentId, serviceDeskInternal, null);
    }

    /**
     * Сохраняет версию текста на момент события. Перед отправкой сравниваем её с текущей, чтобы заметить
     * правку за время ожидания.
     *
     * @param commentId идентификатор комментария или {@code null} для события без комментария
     * @param serviceDeskInternal признак внутренней заметки Service Desk
     * @param eventBody исходный текст для сравнения с текущей редакцией
     */
    public CommentScope(Long commentId, boolean serviceDeskInternal, String eventBody) {
        this.eventBody = eventBody;
        this.commentId = commentId;
        this.serviceDeskInternal = serviceDeskInternal;
    }

    /**
     * Сравнивает текущий текст с версией из очереди. Без сохранённого текста установить факт
     * изменения нельзя.
     *
     * @param currentBody актуальная редакция комментария из Jira
     * @return {@code true}, если сохранённый текст существует и отличается от текущего
     */
    public boolean changedSinceEvent(String currentBody) {
        return eventBody != null && !eventBody.equals(currentBody);
    }

    /**
     * Связывает событие с комментарием для повторной проверки прав. У событий без комментария возвращает
     * {@code null}.
     *
     * @return идентификатор комментария или {@code null} для события без комментария
     */
    public Long commentId() {
        return commentId;
    }

    /**
     * Указывает на внутреннюю заметку Service Desk. Заказчик не видит такую заметку, поэтому для неё
     * действуют отдельные правила доставки.
     *
     * @return {@code true}, если событие относится к внутренней заметке JSM
     */
    public boolean isServiceDeskInternal() {
        return serviceDeskInternal;
    }

    /**
     * Делегирование по такому комментарию не применяется: право видеть внутренний
     * комментарий Service Desk даёт роль агента, а делегат её не обязан иметь —
     * и штатной проверки на это у нас нет, в отличие от ограничения по группе.
     *
     * @return {@code true}, если для комментария запрещено делегирование
     */
    public boolean blocksDelegation() {
        return serviceDeskInternal;
    }
}
