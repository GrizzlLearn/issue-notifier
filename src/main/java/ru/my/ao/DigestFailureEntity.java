package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;
import java.util.Date;

/**
 * Неудачная попытка отправки одному адресату. Отдельная таблица исключает
 * ошибочное подтверждение доставки на узлах с прежней версией плагина.
 */
@SuppressWarnings("unused") // Active Objects определяет столбцы по методам доступа, в том числе при записи через DBParam.
@Table("DIGEST_FAILURE")
public interface DigestFailureEntity extends Entity {
    @Indexed @NotNull
    String getRunKey();
    void setRunKey(String key);
    @NotNull
    String getRecipientKey();
    void setRecipientKey(String key);
    @NotNull
    String getChannel();
    void setChannel(String channel);
    @StringLength(StringLength.UNLIMITED)
    String getIssueIds();
    void setIssueIds(String ids);
    Date getFailedAt();
    void setFailedAt(Date time);
    String getReason();
    void setReason(String reason);
}
