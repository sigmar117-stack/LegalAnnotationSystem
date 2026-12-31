package cn.edu.nju.legal.teaching;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DeadlineTest {
    @Test void onlyBeforeDeadline() {
        var end=Instant.parse("2030-06-20T10:00:00Z");
        assertTrue(TeachingService.accepts(end.minusMillis(1),end));
        assertFalse(TeachingService.accepts(end,end));
        assertFalse(TeachingService.accepts(end.plusMillis(1),end));
    }
}
