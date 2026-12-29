package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.*;

/** Подтверждённая часть сводки. Тексты задач и адреса доставки не храним. */
@SuppressWarnings("unused") // Active Objects определяет столбцы по методам доступа, в том числе при записи через DBParam.
@Table("DIGEST_PART")
public interface DigestPartEntity extends Entity {
    @Indexed @NotNull
    String getRunKey();
    void setRunKey(String key);

    @NotNull
    String getRecipientKey();
    void setRecipientKey(String key);

    @NotNull
    String getChannel();
    void setChannel(String channel);

    /** У подтверждений, записанных до появления детализации, время отсутствует. */
    java.util.Date getSentAt();
    void setSentAt(java.util.Date time);

    @StringLength(StringLength.UNLIMITED)
    String getIssueIds();
    void setIssueIds(String ids);
}
