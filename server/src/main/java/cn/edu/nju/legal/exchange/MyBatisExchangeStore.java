package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.FormalProblem;
import cn.edu.nju.legal.formal.MyBatisFormalWorkspaceStore.JsonCodec;
import java.util.List;
import java.util.Optional;
import static cn.edu.nju.legal.exchange.ExchangeData.*;
import static cn.edu.nju.legal.exchange.ExchangeMapper.*;

public final class MyBatisExchangeStore implements ExchangeStore {
    private final ExchangeMapper mapper;
    private final JsonCodec json;
    public MyBatisExchangeStore(ExchangeMapper mapper,JsonCodec json) { this.mapper=mapper; this.json=json; }
    private static void one(int count) {
        if (count != 1) throw new IllegalStateException("Expected exactly one export row");
    }
    private Row row(ExportRecord record,Status expected,byte[] archive) {
        return new Row(record.id(),record.teamId(),record.actorId(),record.requestId(),record.fingerprint(),record.createdAt(),
                record.status(),expected,json.encode(record),archive);
    }
    private Optional<ExportRecord> decode(String value) {
        return Optional.ofNullable(value).map(v -> json.decode(v,ExportRecord.class));
    }
    @Override public Optional<ExportRecord> lockRequest(Request request) {
        mapper.reserve(new Row(request.exportId(),request.teamId(),request.actorId(),request.requestId(),request.fingerprint(),
                request.at(),Status.PENDING,null,null,null));
        var found = mapper.lockRequest(new RequestKey(request.teamId(),request.actorId(),request.requestId()));
        if (found == null) throw new IllegalStateException("Export reservation missing");
        if (!request.fingerprint().equals(found.fingerprint()))
            throw new FormalProblem(409,"REQUEST_CONFLICT","请求号已用于不同导出参数");
        if (found.payload() == null && !found.id().equals(request.exportId()))
            throw new IllegalStateException("Export reservation has an unexpected identity");
        return decode(found.payload());
    }
    @Override public void initialize(ExportRecord record) { one(mapper.initialize(row(record,Status.PENDING,null))); }
    @Override public Optional<ExportRecord> lockExport(String team,String id) {
        return decode(mapper.lockExport(new Key(team,id)));
    }
    @Override public List<ExportRecord> list(String team,Status status,long offset,int size) {
        return mapper.selectPage(new PageKey(team,status,offset,size)).stream().map(v -> json.decode(v,ExportRecord.class)).toList();
    }
    @Override public int count(String team,Status status) { return mapper.countByTeam(new PageKey(team,status,0,0)); }
    @Override public void update(ExportRecord before,ExportRecord after,byte[] archive) {
        one(mapper.update(row(after,before.status(),archive)));
    }
    @Override public Optional<byte[]> archive(String team,String id) {
        return Optional.ofNullable(mapper.selectArchive(new Key(team,id))).map(ArchiveRow::artifact);
    }
}
