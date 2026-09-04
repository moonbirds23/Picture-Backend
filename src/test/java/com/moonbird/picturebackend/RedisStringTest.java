package com.moonbird.picturebackend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_EXTERNAL_INTEGRATION_TESTS", matches = "true")
public class RedisStringTest {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Test
    public void testRedisStringOperations() {
        ValueOperations<String, String> valueOps = stringRedisTemplate.opsForValue();
        String key = "testKey";

        // 1. 测试新增/更新
        valueOps.set(key, "testValue");
        assertEquals("testValue", valueOps.get(key)); // 使用JUnit的断言

        // 2. 测试修改
        valueOps.set(key, "updatedValue");
        assertEquals("updatedValue", valueOps.get(key));

        // 3. 测试查询
        assertNotNull(valueOps.get(key));
        assertEquals("updatedValue", valueOps.get(key));

        // 4. 测试删除
        stringRedisTemplate.delete(key);
        assertNull(valueOps.get(key));
    }
}
