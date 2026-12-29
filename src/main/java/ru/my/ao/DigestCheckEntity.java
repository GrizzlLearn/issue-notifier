package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.*;
import java.util.Date;

/** Задачи одной страницы поиска с одинаковым результатом отбора в рамках одной попытки. */
@SuppressWarnings("unused") // Active Objects определяет столбцы по методам доступа, в том числе при записи через DBParam.
@Table("DIGEST_CHECK")
public interface DigestCheckEntity extends Entity {
    @Indexed @NotNull
    String getRunKey();
    void setRunKey(String key);
    Date getCheckedAt();
    void setCheckedAt(Date time);
    int getAttempt();
    void setAttempt(int number);
    long getFirstIssue();
    void setFirstIssue(long id);
    long getLastIssue();
    void setLastIssue(long id);
    @StringLength(StringLength.UNLIMITED)
    String getIssueIds();
    void setIssueIds(String ids);
    @StringLength(StringLength.UNLIMITED)
    String getDecision();
    void setDecision(String decision);
}
