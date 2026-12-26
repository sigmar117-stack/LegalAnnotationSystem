package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.formal.FormalProblem;
import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.team.MemberHandoffGuard;
import cn.edu.nju.legal.team.TeamAccess;
import cn.edu.nju.legal.team.TeamRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "LEGAL_MEASURE_HANDOFF", matches = "true")
@EnabledIfEnvironmentVariable(named = "LEGAL_FORMAL_TEST_DB_URL", matches = ".+")
class FormalHandoffMeasurementsTests extends FormalPlatformTestSupport {
    private static final int SAMPLES = 20;
    private static final int WARMUP = 3;
    private static final int LOCK_SAMPLES = 3;
    private static final long HOLD_MS = 200;

    @Autowired TeamAccess teamAccess;
    @Autowired MemberHandoffGuard guard;

    record Counters(long selects, long picoseconds) { }
    record QuerySample(long elapsedNs, Counters sql) { }
    record WaitSample(long observedNs, long requestNs) { }

    @Test
    void baselineForOneTwentyAndOneHundredTasks() throws Exception {
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            // Observe the measured connection from a separate session, keeping measurement queries out of its counters.
            var observer = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            int seeded = 0;
            for (int count : List.of(1, 20, 100)) {
                while (seeded < count) {
                    seedTask(seeded == 0);
                    seeded++;
                }
                for (int i = 0; i < WARMUP; i++) measureQuery(observer);
                List<QuerySample> samples = new ArrayList<>();
                for (int i = 0; i < SAMPLES; i++) samples.add(measureQuery(observer));
                printQuery(count, samples);
                if (count == 1 || count == 100) {
                    for (int i = 1; i <= LOCK_SAMPLES; i++) {
                        WaitSample result = measureWait(observer);
                        System.out.printf(Locale.ROOT,
                            "HANDOFF_LOCK tasks=%d sample=%d confirmed_min_ms=%.3f request_ms=%.3f%n",
                            count, i, millis(result.observedNs()), millis(result.requestNs()));
                    }
                }
            }
        }
        assertEquals(1, roleCount(FIRST, "ANNOTATOR"));
        assertEquals(0, membershipAuditCount());
    }

    private void seedTask(boolean relevant) {
        // Keep exactly one target assignment while the number of unrelated tasks grows.
        var annotators = relevant ? List.of(FIRST, SECOND) : List.of(SECOND, REPLACEMENT);
        var item = new FormalTaskService.ItemInput(revision, null, null, annotators);
        var input = new FormalTaskService.CreateInput("交接基准", GUIDE, Instant.now().plusSeconds(1800),
            CURATOR, List.of(CURATOR), List.of(item), id());
        var task = tasks.create(team, OWNER, input).task();
        tasks.start(team, OWNER, task.id(), id());
    }

    private QuerySample measureQuery(JdbcTemplate observer) {
        var measured = new AtomicReference<QuerySample>();
        FormalProblem rejected = assertThrows(FormalProblem.class, () -> inTransaction(() -> {
            long connection = connectionId();
            // The caller normally holds this lock before invoking the guard.
            teamAccess.lockMembershipScope(team, false);
            Counters before = counters(observer, connection);
            long started = System.nanoTime();
            try {
                guard.requireHandoffComplete(team, OWNER, FIRST, Set.of(TeamRole.ANNOTATOR));
                return null;
            } finally {
                long elapsed = System.nanoTime() - started;
                Counters after = counters(observer, connection);
                measured.set(new QuerySample(elapsed, new Counters(
                    after.selects() - before.selects(), after.picoseconds() - before.picoseconds())));
            }
        }));
        assertEquals("INVALID_STATE", rejected.code());
        QuerySample sample = measured.get();
        assertTrue(sample.sql().selects() > 0 && sample.sql().picoseconds() > 0,
            "MySQL Performance Schema must collect statement summaries");
        return sample;
    }

    private static Counters counters(JdbcTemplate observer, long connection) {
        return observer.queryForObject("""
            SELECT COALESCE(SUM(s.COUNT_STAR),0), COALESCE(SUM(s.SUM_TIMER_WAIT),0)
            FROM performance_schema.events_statements_summary_by_thread_by_event_name s
            JOIN performance_schema.threads t ON t.THREAD_ID=s.THREAD_ID
            WHERE t.PROCESSLIST_ID=? AND s.EVENT_NAME='statement/sql/select'
            """, (row, index) -> new Counters(row.getLong(1), row.getLong(2)), connection);
    }

    private WaitSample measureWait(JdbcTemplate observer) throws Exception {
        var holding = new CompletableFuture<Long>();
        var requesting = new CompletableFuture<Long>();
        var release = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> inTransaction(() -> {
                teamAccess.lockMembershipScope(team, true);
                holding.complete(connectionId());
                await(release);
                return null;
            }));
            long blocker = holding.get(10, TimeUnit.SECONDS);
            Future<Long> waiter = pool.submit(() -> {
                long started = System.nanoTime();
                FormalProblem rejected = assertThrows(FormalProblem.class, () -> inTransaction(() -> {
                    requesting.complete(connectionId());
                    return teamService.updateRoles(OWNER, team, FIRST, List.of());
                }));
                assertEquals("INVALID_STATE", rejected.code());
                return System.nanoTime() - started;
            });
            long blocked = requesting.get(10, TimeUnit.SECONDS);
            long observed = waitForTeamRow(observer, blocked, blocker);
            Thread.sleep(HOLD_MS);
            long confirmed = System.nanoTime() - observed;
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            long request = waiter.get(10, TimeUnit.SECONDS);
            assertTrue(request >= confirmed);
            return new WaitSample(confirmed, request);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private long connectionId() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class));
    }

    private static long waitForTeamRow(JdbcTemplate observer, long blocked, long blocker) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            Integer waits = observer.queryForObject("""
                SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                JOIN performance_schema.data_locks l ON l.ENGINE=w.ENGINE AND l.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID
                JOIN performance_schema.threads requesting ON requesting.THREAD_ID=w.REQUESTING_THREAD_ID
                JOIN performance_schema.threads blocking ON blocking.THREAD_ID=w.BLOCKING_THREAD_ID
                WHERE requesting.PROCESSLIST_ID=? AND blocking.PROCESSLIST_ID=?
                  AND l.OBJECT_SCHEMA=DATABASE() AND l.OBJECT_NAME='team' AND l.INDEX_NAME='PRIMARY'
                """, Integer.class, blocked, blocker);
            if (waits != null && waits > 0) return System.nanoTime();
            Thread.sleep(10);
        } while (System.nanoTime() < until);
        throw new AssertionError("MySQL did not observe the expected team row lock wait");
    }

    private static void printQuery(int tasks, List<QuerySample> samples) {
        long[] durations = samples.stream().mapToLong(QuerySample::elapsedNs).sorted().toArray();
        long[] sql = samples.stream().mapToLong(s -> s.sql().picoseconds()).sorted().toArray();
        var counts = samples.stream().mapToLong(s -> s.sql().selects()).summaryStatistics();
        System.out.printf(Locale.ROOT,
            "HANDOFF_QUERY tasks=%d samples=%d guard_p50_ms=%.3f guard_p95_ms=%.3f sql_p50_ms=%.3f sql_p95_ms=%.3f selects_min=%d selects_max=%d%n",
            tasks, samples.size(), millis(percentile(durations, 50)), millis(percentile(durations, 95)),
            percentile(sql, 50) / 1e9, percentile(sql, 95) / 1e9, counts.getMin(), counts.getMax());
    }

    private static long percentile(long[] sorted, int percentile) {
        return sorted[(int) Math.ceil(sorted.length * percentile / 100.0) - 1];
    }

    private static double millis(long nanoseconds) { return nanoseconds / 1e6; }
}
