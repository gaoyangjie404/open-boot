package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:dashboard-api;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=dashboard-api-test-secret"
})
@AutoConfigureMockMvc
class DashboardApiTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired JdbcTemplate jdbc;

    @Test
    void adminSeesAggregatedMetricsAndTenantScope() throws Exception {
        Account otherTenant = new Account();
        otherTenant.tenantId = "other";
        otherTenant.username = "admin";
        otherTenant.passwordHash = "not-used";
        otherTenant.roleCode = "ADMIN";
        accounts.insert(otherTenant);
        Account member = new Account();
        member.tenantId = "default";
        member.username = "member";
        member.passwordHash = "not-used";
        member.roleCode = "MEMBER";
        accounts.insert(member);

        long startOfDay = java.time.Instant.now().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        jdbc.update("INSERT INTO sys_notice(tenant_id,title,content,notice_type,severity,status,creator_id) "
                + "VALUES ('default','升级公告','本周维护','NOTICE','NORMAL','PUBLISHED',1)");
        jdbc.update("INSERT INTO sys_notice_recipient(tenant_id,notice_id,user_id) "
                + "SELECT 'default',id," + accounts.find("default", "admin").id + " FROM sys_notice WHERE tenant_id='default'");
        jdbc.update("INSERT INTO sys_audit_event(tenant_id,category,action_name,http_method,route,http_status,"
                + "peer_ip,browser_name,os_name,duration_ms,occurred_ms,request_id) "
                + "VALUES ('default','logins','登录','POST','/api/auth/login',200,'127.0.0.1','Chrome','Windows',12,"
                + (startOfDay + 1000) + ",'11111111-1111-1111-1111-111111111111')");

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(accounts.find("default", "admin").id);
            mvc.perform(get("/api/system/dashboard")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.users").value(2))
                    .andExpect(jsonPath("$.admins").value(1))
                    .andExpect(jsonPath("$.members").value(1))
                    .andExpect(jsonPath("$.tenants").value(1))
                    .andExpect(jsonPath("$.loginToday").value(1))
                    .andExpect(jsonPath("$.loginFailuresToday").value(0))
                    .andExpect(jsonPath("$.pendingSupport").value(0))
                    .andExpect(jsonPath("$.knowledge").value(0))
                    .andExpect(jsonPath("$.recentNotices.length()").value(1))
                    .andExpect(jsonPath("$.recentNotices[0].title").value("升级公告"))
                    .andExpect(jsonPath("$.services").isNotEmpty())
                    .andExpect(jsonPath("$.services.components.length()").value(2))
                    .andExpect(jsonPath("$.cache").isNotEmpty());
        }
    }

    @Test
    void memberWithoutUserMenuSeesNullUserSection() throws Exception {
        Account member = new Account();
        member.tenantId = "default";
        member.username = "member-no-menu";
        member.passwordHash = "not-used";
        member.roleCode = "MEMBER";
        accounts.insert(member);

        jdbc.update("INSERT INTO sys_notice(tenant_id,title,content,notice_type,severity,status,creator_id) "
                + "VALUES ('default','仅管理员可见','定向通知','NOTICE','NORMAL','PUBLISHED',1)");
        jdbc.update("INSERT INTO sys_notice_recipient(tenant_id,notice_id,user_id) "
                + "SELECT 'default',id," + accounts.find("default", "admin").id + " FROM sys_notice WHERE tenant_id='default' AND title='仅管理员可见'");

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(member.id);
            mvc.perform(get("/api/system/dashboard")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.users", nullValue()))
                    .andExpect(jsonPath("$.services", nullValue()))
                    .andExpect(jsonPath("$.cache", nullValue()))
                    .andExpect(jsonPath("$.recentNotices.length()").value(0));
        }
    }
}
