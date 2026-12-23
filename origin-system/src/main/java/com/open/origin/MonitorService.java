package com.open.origin;

import javax.sql.DataSource;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.time.Instant;
import java.util.List;
import java.util.Properties;

@Service
public class MonitorService {
    private final AccessService access;
    private final Environment environment;
    private final JdbcTemplate jdbc;
    private final RedisConnectionFactory redis;
    private final DataSource dataSource;

    public MonitorService(AccessService access, Environment environment, JdbcTemplate jdbc,
                          RedisConnectionFactory redis, DataSource dataSource) {
        this.access = access;
        this.environment = environment;
        this.jdbc = jdbc;
        this.redis = redis;
        this.dataSource = dataSource;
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

    public record Disk(String path, Long totalBytes, Long freeBytes, Long usableBytes, double usedPercent) {}
    public record Server(String status, String osName, String osVersion, int availableProcessors,
                         double systemLoadAverage, double systemCpuLoad, long uptimeMs,
                         long processResidentBytes, long processVirtualBytes,
                         long systemTotalBytes, long systemFreeBytes, List<Disk> disks) {}
    public record Pool(String poolName, int activeConnections, int idleConnections, int totalConnections,
                       int threadsAwaitingConnection, int maxPoolSize, int minIdle,
                       long connectionTimeoutMs) {}

    /** Sampled metrics shared by the monitoring pages and the alert scanner. */
    public record LiveMetrics(double heapUsedPercent, double systemCpuLoad, double systemMemoryUsedPercent,
                              boolean mysqlUp, boolean redisUp, int poolWaiting) {}

    public Services services() {
        access.require("services", false);
        return servicesData();
    }

    public Cache cache() {
        access.require("cache", false);
        return cacheData();
    }

    public Server server() {
        access.require("services", false);
        return serverData();
    }

    public Pool pool() {
        access.require("services", false);
        return poolData();
    }

    public Services servicesData() {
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

    public Server serverData() {
        var os = ManagementFactory.getOperatingSystemMXBean();
        var disks = new java.util.ArrayList<Disk>();
        for (var path : FileSystems.getDefault().getRootDirectories()) disks.add(disk(path));
        long total = disks.stream().mapToLong(d -> d.totalBytes()).sum();
        long free = disks.stream().mapToLong(d -> d.freeBytes()).sum();
        double load = os.getSystemLoadAverage();
        return new Server("UP", os.getName(), os.getVersion(), os.getAvailableProcessors(),
                load < 0 ? 0 : load, cpuLoad(), ManagementFactory.getRuntimeMXBean().getUptime(),
                processResidentBytes(), processVirtualBytes(), total, free, disks);
    }

    private Disk disk(java.nio.file.Path path) {
        try {
            var store = path.getFileSystem().provider().getFileStore(path);
            long total = store.getTotalSpace();
            long free = path.toFile().getFreeSpace();
            long usable = store.getUsableSpace();
            double used = total > 0 ? (double) (total - free) / total * 100 : 0;
            return new Disk(path.toString(), total, free, usable, used);
        } catch (Exception e) {
            return new Disk(path.toString(), null, null, null, 0);
        }
    }

    /** One warm-up sample so the first reading is not pinned at 0. */
    private double cpuLoad() {
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        try { os.getSystemCpuLoad(); } catch (Exception ignored) { /* not available on every platform */ }
        double load = os.getSystemCpuLoad();
        return load < 0 ? 0 : load;
    }

    private long processResidentBytes() {
        return ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getUsed();
    }

    private long processVirtualBytes() {
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    /** HikariCP pool snapshot: live connection counts plus the configured pool shape. */
    public Pool poolData() {
        try {
            var hikari = dataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class);
            var mx = hikari.getHikariPoolMXBean();
            return new Pool(hikari.getPoolName(), mx.getActiveConnections(), mx.getIdleConnections(),
                    mx.getTotalConnections(), mx.getThreadsAwaitingConnection(), hikari.getMaximumPoolSize(),
                    hikari.getMinimumIdle(), hikari.getConnectionTimeout());
        } catch (Exception e) {
            return new Pool("HikariPool", -1, -1, -1, -1, -1, -1, -1);
        }
    }

    /** Sampling without a login session; used by the alert scanner between checks. */
    public LiveMetrics liveMetrics() {
        var memory = ManagementFactory.getMemoryMXBean();
        var heap = memory.getHeapMemoryUsage();
        double heapPercent = heap.getMax() > 0 ? (double) heap.getUsed() / heap.getMax() * 100 : 0;
        long total = 0, free = 0;
        for (var path : FileSystems.getDefault().getRootDirectories()) {
            try {
                var store = path.getFileSystem().provider().getFileStore(path);
                total += store.getTotalSpace();
                free += path.toFile().getFreeSpace();
            } catch (Exception ignored) { /* unreadable volume is skipped */ }
        }
        double memoryPercent = total > 0 ? (double) (total - free) / total * 100 : 0;
        var pool = poolData();
        return new LiveMetrics(heapPercent, cpuLoad(), memoryPercent, isUp(checkDatabase()), isUp(checkRedis()),
                pool.threadsAwaitingConnection());
    }

    private static boolean isUp(Component component) { return "UP".equals(component.status); }

    public Cache cacheData() {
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
