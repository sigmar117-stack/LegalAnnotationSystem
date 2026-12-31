package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AccountRulesTest {
    @Test
    void normalizesEmailAndRejectsInvalidFormat() {
        assertEquals("admin@test.local", AccountRules.normalizeEmail("  Admin@Test.Local "));
        assertEquals("admin@test.local", AccountRules.requireEmail(" Admin@Test.Local "));
        ApiException error = assertThrows(ApiException.class, () -> AccountRules.requireEmail("not-an-email"));
        assertEquals(422, error.getStatus());
        assertEquals("INVALID_ARGUMENT", error.getCode());
    }

    @Test
    void validatesRequiredTextAndLength() {
        assertEquals("甲团", AccountRules.requireText("  甲团 ", "团体名称", 200));
        assertEquals(422, assertThrows(ApiException.class,
            () -> AccountRules.requireText("  ", "团体名称", 200)).getStatus());
        assertEquals(422, assertThrows(ApiException.class,
            () -> AccountRules.requireText("x".repeat(201), "团体名称", 200)).getStatus());
    }

    @Test
    void validatesPasswordLength() {
        assertEquals(422, assertThrows(ApiException.class,
            () -> AccountRules.requirePassword("short")).getStatus());
        assertEquals("test2026", AccountRules.requirePassword("test2026"));
    }
}
