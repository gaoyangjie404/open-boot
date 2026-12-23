package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:alerts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=alert-test-secret"
})
@AutoConfigureMockMvc
class AlertManagementTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AlertService alerts;
    @Autowired AccountMapper accounts;

    private long actorId() {
        Account manager = accounts.find("default", "admin");
        return manager == null ? 1L : manager.id;
    }

    private long createRule(String name, String metric, String operator, double threshold) throws Exception {
        var response = mvc.perform(post("/api/system/alerts/rules").contentType("application/json")
                .content("{\"name\":\"" + name + "\",\"metric\":\"" + metric + "\",\"operator\":\"" + operator
                        + "\",\"threshold\":" + threshold + ",\"severity\":\"WARNING\",\"enabled\":true}"))
                .andExpect(status().isOk()).andReturn();
        return Long.parseLong(response.getResponse().getContentAsString().trim());
    }

    @Test
    void ruleCrudEnforcesTenantScopeAndRevision() throws Exception {
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(actorId());
            long ruleId = createRule("CRUD 堆内存告警", "heap-used-percent", "gt", 90);
            mvc.perform(get("/api/system/alerts/rules/page?keyword=CRUD"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].name").value("CRUD 堆内存告警"))
                    .andExpect(jsonPath("$.items[0].metric").value("heap-used-percent"))
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items.length()").value(1));

            mvc.perform(get("/api/system/alerts/rules/" + ruleId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.threshold").value(90.0));

            mvc.perform(post("/api/system/alerts/rules").contentType("application/json")
                    .content("{\"name\":\"CRUD 堆内存告警\",\"metric\":\"cpu-load\",\"operator\":\"gt\",\"threshold\":80,\"severity\":\"NORMAL\"}"))
                    .andExpect(status().isBadRequest());

            mvc.perform(put("/api/system/alerts/rules/" + ruleId + "?revision=0").contentType("application/json")
                    .content("{\"name\":\"CRUD 堆内存告警改\",\"metric\":\"heap-used-percent\",\"operator\":\"gte\",\"threshold\":95,\"severity\":\"CRITICAL\",\"enabled\":true}"))
                    .andExpect(status().isOk());

            mvc.perform(put("/api/system/alerts/rules/" + ruleId + "?revision=0").contentType("application/json")
                    .content("{\"name\":\"CRUD 堆内存告警改2\",\"metric\":\"heap-used-percent\",\"operator\":\"gte\",\"threshold\":99,\"severity\":\"CRITICAL\",\"enabled\":true}"))
                    .andExpect(status().isConflict());

            mvc.perform(get("/api/system/alerts/rules/" + ruleId))
                    .andExpect(jsonPath("$.revision").value(1));

            mvc.perform(delete("/api/system/alerts/rules/" + ruleId + "?revision=1"))
                    .andExpect(status().isOk());
            mvc.perform(get("/api/system/alerts/rules/" + ruleId)).andExpect(status().isNotFound());
        }
    }

    @Test
    void scanFiresAndResolvesEventsAndPublishesNotices() throws Exception {
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(actorId());
            createRule("扫描 堆内存告警", "heap-used-percent", "gt", 0);
            createRule("MySQL 失联", "mysql-up", "eq", 0);
        }

        alerts.scan();

        Integer firing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_alert_event WHERE tenant_id='default' AND rule_id=(SELECT id FROM sys_alert_rule WHERE tenant_id='default' AND name='扫描 堆内存告警') AND status='FIRING'",
                Integer.class);
        Integer quiet = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_alert_event WHERE tenant_id='default' AND rule_id=(SELECT id FROM sys_alert_rule WHERE tenant_id='default' AND name='MySQL 失联')",
                Integer.class);
        if (firing == null || firing != 1) throw new AssertionError("触发事件未落库");
        if (quiet == null || quiet != 0) throw new AssertionError("可用性规则不应触发");
        Integer notices = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_notice WHERE tenant_id='default' AND notice_type='ALERT' AND title='告警：扫描 堆内存告警'",
                Integer.class);
        if (notices == null || notices != 1) throw new AssertionError("告警通知未发布");

        // A FIRING event for a healthy rule resolves on the next scan.
        Long mysqlRule = jdbc.queryForObject("SELECT id FROM sys_alert_rule WHERE tenant_id='default' AND name='MySQL 失联'", Long.class);
        jdbc.update("INSERT INTO sys_alert_event(tenant_id,rule_id,metric,severity,message,status) VALUES ('default',?,'mysql-up','WARNING','测试注入','FIRING')", mysqlRule);
        alerts.scan();

        Integer resolved = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_alert_event WHERE tenant_id='default' AND status='RESOLVED'",
                Integer.class);
        if (resolved == null || resolved != 1) throw new AssertionError("恢复事件未结案");
    }

    @Test
    void serverAndPoolEndpointsReportLiveMetrics() throws Exception {
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(actorId());
            mvc.perform(get("/api/system/monitor/server"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.osName").exists())
                    .andExpect(jsonPath("$.disks").isArray());
            mvc.perform(get("/api/system/monitor/pool"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.poolName").exists())
                    .andExpect(jsonPath("$.maxPoolSize").isNumber());
        }
    }

    @Test
    void eventsPageJoinsRuleNameAndFiltersStatus() throws Exception {
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(actorId());
            long ruleId = createRule("事件规则 X", "pool-waiting", "lt", 1);
            alerts.scan();
            mvc.perform(get("/api/system/alerts/events/page?status=FIRING"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].ruleName").value("事件规则 X"));
            mvc.perform(get("/api/system/alerts/events/page?status=BOGUS"))
                    .andExpect(status().isBadRequest());
            mvc.perform(delete("/api/system/alerts/rules/" + ruleId + "?revision=0"))
                    .andExpect(status().isOk());
        }
    }
}
