package cn.edu.nju.legal.teaching;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Component
@EnableScheduling
@ConditionalOnProperty(name="legal.publication.enabled",matchIfMissing=true)
public record PublicationJob(JdbcTemplate db,TeachingService service,Clock clock) {
    @Scheduled(fixedDelayString="${legal.publication.delay-ms:30000}")
    public void scan() {
        var groups=db.query("""
            SELECT DISTINCT class_id FROM exercise WHERE auto_publish=1
            AND published_at IS NULL AND deadline<=?
            """,(r,n)->r.getString(1),Timestamp.from(clock.instant()));
        for (String group:groups) service.publishDue(group);
    }
}
