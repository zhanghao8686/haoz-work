package com.haoz.openwork.common.id;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ULID 生成器格式与唯一性单元测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
class UlidGeneratorTest {

    @Test
    void shouldGenerateUniquePrefixedIds() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String id = UlidGenerator.nextId("org");
            assertTrue(id.matches("^org_[0-9a-hjkmnp-tv-z]{26}$"), "格式应匹配 org_ + 26 位 Crockford Base32: " + id);
            assertTrue(ids.add(id));
        }
    }
}
