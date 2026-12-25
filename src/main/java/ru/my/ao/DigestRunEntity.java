package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.*;
import java.util.Date;

/** Одна запись на правило и плановую локальную минуту Jira. */
@Table("DIGEST_RUN")
public interface DigestRunEntity extends Entity {
    @Unique @NotNull
    String getRunKey();
    void setRunKey(String key);

    @Indexed @NotNull
    String getRuleId();
    void setRuleId(String id);

    @Indexed @NotNull
    Date getScheduledAt();
    void setScheduledAt(Date time);

    Date getStartedAt();
    void setStartedAt(Date time);

    Date getNextAttempt();
    void setNextAttempt(Date time);

    int getAttempts();
    void setAttempts(int attempts);

    int getErrors();
    void setErrors(int errors);

    String getOutcome();
    void setOutcome(String outcome);
}
