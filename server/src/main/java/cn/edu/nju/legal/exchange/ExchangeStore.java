package cn.edu.nju.legal.exchange;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import static cn.edu.nju.legal.exchange.ExchangeData.*;

/** Reservation, artifact and status updates use the formal task transaction runner. */
public interface ExchangeStore {
    record Request(String teamId, String actorId, String requestId, String fingerprint, String exportId, Instant at) { }
    Optional<ExportRecord> lockRequest(Request request);
    void initialize(ExportRecord record);
    Optional<ExportRecord> lockExport(String teamId, String id);
    List<ExportRecord> list(String teamId, Status status, long offset, int size);
    int count(String teamId, Status status);
    void update(ExportRecord before, ExportRecord after, byte[] archive);
    Optional<byte[]> archive(String teamId, String id);
}
