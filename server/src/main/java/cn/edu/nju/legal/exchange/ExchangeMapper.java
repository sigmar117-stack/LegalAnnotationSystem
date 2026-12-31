package cn.edu.nju.legal.exchange;

import java.time.Instant;
import java.util.List;
import static cn.edu.nju.legal.exchange.ExchangeData.*;

@org.apache.ibatis.annotations.Mapper
public interface ExchangeMapper {
    record Key(String teamId,String id) { }
    record RequestKey(String teamId,String actorId,String requestId) { }
    record PageKey(String teamId,Status status,long offset,int size) { }
    record RequestRow(String id,String fingerprint,String payload) { }
    record ArchiveRow(byte[] artifact) { }
    record Row(String id,String teamId,String actorId,String requestId,String fingerprint,Instant createdAt,
               Status status,Status expectedStatus,String payload,byte[] archive) { }
    int reserve(Row row);
    RequestRow lockRequest(RequestKey key);
    int initialize(Row row);
    String lockExport(Key key);
    List<String> selectPage(PageKey key);
    int countByTeam(PageKey key);
    int update(Row row);
    ArchiveRow selectArchive(Key key);
}
