package cn.edu.nju.legal.common;

import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AuditMapper {
    int insert(AuditRow row);

    record AuditRow(String actorId, String orgType, String orgId, String objectId, String action,
                    String result, Instant at) {
    }
}
