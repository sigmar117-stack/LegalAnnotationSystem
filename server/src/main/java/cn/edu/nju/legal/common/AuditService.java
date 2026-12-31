package cn.edu.nju.legal.common;

import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final AuditMapper mapper;
    private final Clock clock;

    public AuditService(AuditMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public void success(String actorId, String orgType, String orgId, String objectId, String action) {
        record(actorId, orgType, orgId, objectId, action, "SUCCESS");
    }

    public void success(String actorId, String orgType, String orgId, String objectId, String action, Instant at) {
        mapper.insert(new AuditMapper.AuditRow(actorId, orgType, orgId, objectId, action, "SUCCESS", at));
    }

    public void record(String actorId, String orgType, String orgId, String objectId, String action, String result) {
        Instant now = Instant.now(clock);
        mapper.insert(new AuditMapper.AuditRow(actorId, orgType, orgId, objectId, action, result, now));
    }
}
