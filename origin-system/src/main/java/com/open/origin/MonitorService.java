package com.open.origin;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.List;
import java.util.Properties;

@Service
public class MonitorService {
    private final AccessService access;
    private final Environment environment;
    private final JdbcTemplate jdbc;
    private final RedisConnectionFactory redis;

    public MonitorService(AccessService access, Environment environment, JdbcTemplate jdbc,
                          RedisConnectionFactory redis) {
        this.access = access;
        this.environment = environment;
        this.jdbc = jdbc;
        this.redis = redis;
    }

    public record Component(String name, String status, String detail, long responseTimeMs) {}
    public record Instance(String name, String status, String javaVersion, long uptimeMs,
                           long heapUsedBytes, long heapCommittedBytes, long heapMaxBytes,
                           long nonHeapUsedBytes, int threadCount, int peakThreadCount,
                           int availableProcessors) {}
    public record Services(String checkedAt, Instance instance, List<Component> components) {}
    public record Cache(String status, String scope, String redisVersion, Long uptimeSeconds,
                        Long databaseKeys, Long usedMemoryBytes, Long peakMemoryBytes,
                        Long maxMemoryBytes, Long connectedClients, Long totalCommandsProcessed,
                        Long instantaneousOpsPerSecond, Long keyspaceHits, Long keyspaceMisses,
                        Double hitRate) {}

    public Services services() {
        access.require("services", false);
        var runtime = ManagementFactory.getRuntimeMXBean();
        var memory = ManagementFactory.getMemoryMXBean();
        var heap = memory.getHeapMemoryUsage();
        var nonHeap = memory.getNonHeapMemoryUsage();
        var threads = ManagementFactory.getThreadMXBean();
        var instance = new Instance(environment.getProperty("spring.application.name", "origin-system-service"),
                "UP", System.getProperty("java.version"), runtime.getUptime(), heap.getUsed(), heap.getCommitted(),
                heap.getMax(), nonHeap.getUsed(), threads.getThreadCount(), threads.getPeakThreadCount(),
                Runtime.getRuntime().availableProcessors());
        return new Services(Instant.now().toString(), instance, List.of(checkDatabase(), checkRedis()));
    }

    private Component checkDatabase() {
        long started = System.nanoTime();
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            return new Component("MySQL", "UP", "连接正常", elapsedMs(started));
        } catch (Exception ignored) {
            return new Component("MySQL", "DOWN", "连接失败", elapsedMs(started));
        }
    }

    private Component checkRedis() {
        long started = System.nanoTime();
        try (var connection = redis.getConnection()) {
            boolean up = "PONG".equalsIgnoreCase(connection.ping());
            return new Component("Redis", up ? "UP" : "DOWN", up ? "连接正常" : "健康检查未通过", elapsedMs(started));
        } catch (Exception ignored) {
            return new Component("Redis", "DOWN", "连接失败", elapsedMs(started));
        }
    }

    public Cache cache() {
        access.require("cache", false);
        try (var connection = redis.getConnection()) {
            Properties info = connection.serverCommands().info();
            long hits = value(info, "keyspace_hits", 0L);
            long misses = value(info, "keyspace_misses", 0L);
            long lookups = hits + misses;
            return new Cache("UP", "共享 Redis 数据库；不返回缓存键名或键值",
                    info.getProperty("redis_version"), value(info, "uptime_in_seconds"),
                    connection.serverCommands().dbSize(), value(info, "used_memory"),
                    value(info, "used_memory_peak"), value(info, "maxmemory"),
                    value(info, "connected_clients"), value(info, "total_commands_processed"),
                    value(info, "instantaneous_ops_per_sec"), hits, misses,
                    lookups == 0 ? 0.0 : (double) hits / lookups);
        } catch (Exception ignored) {
            return new Cache("DOWN", "共享 Redis 数据库；不返回缓存键名或键值",
                    null, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    private static Long value(Properties info, String name) {
        return value(info, name, null);
    }

    private static long value(Properties info, String name, long fallback) {
        Long value = value(info, name, (Long) null);
        return value == null ? fallback : value;
    }

    private static Long value(Properties info, String name, Long fallback) {
        try {
            String raw = info.getProperty(name);
            return raw == null ? fallback : Long.parseLong(raw);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
