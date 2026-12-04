package com.mckay.engine.cache;

import io.lettuce.core.RedisClient;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;

import java.util.LinkedHashSet;
import java.util.Set;

/** Lettuce 适配：连接 Redis 的 get/setex/del + SCAN listKeys（薄胶水，真实 Redis 集成在 EngineContext/手工 smoke 验证）。 */
public class LettuceRedisBackend implements RedisBackend, AutoCloseable {
    private final RedisClient client;
    private final RedisCommands<String, String> commands;

    public LettuceRedisBackend(String redisUri) {
        this.client = RedisClient.create(redisUri);
        StatefulRedisConnection<String, String> connection = client.connect();
        this.commands = connection.sync();
    }

    @Override
    public String get(String key) { return commands.get(key); }

    @Override
    public void setex(String key, long ttlSeconds, String value) { commands.setex(key, ttlSeconds, value); }

    @Override
    public void delete(String key) { commands.del(key); }

    /** SCAN 按前缀枚举 key（MATCH prefix*），供缓存失效 deleteByPrefix 用；避免 KEYS 阻塞主线程。 */
    @Override
    public Set<String> listKeys(String prefix) {
        Set<String> keys = new LinkedHashSet<>();
        ScanArgs args = ScanArgs.Builder.matches(prefix + "*").limit(100);
        var cursor = commands.scan(args);
        keys.addAll(cursor.getKeys());
        while (!cursor.isFinished()) {
            cursor = commands.scan(cursor, args);
            keys.addAll(cursor.getKeys());
        }
        return keys;
    }

    /** 释放 Lettuce 连接池与线程资源（Task 4 可注册为 @PreDestroy）。 */
    @Override
    public void close() { client.shutdown(); }
}
