package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.*;

/** Подтверждённая часть сводки. Тексты задач и адреса доставки не храним. */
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

    @StringLength(StringLength.UNLIMITED)
    String getIssueIds();
    void setIssueIds(String ids);
}
