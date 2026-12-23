package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:account-security;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=account-security-secret"
})
@AutoConfigureMockMvc
class AccountSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired JdbcTemplate jdbc;

    private String login(String tenant, String username, String password) throws Exception {
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getTokenValue).thenReturn("issued-token");
            token.when(() -> StpUtil.login(any())).thenAnswer(call -> null);
            var response = mvc.perform(post("/api/auth/login").contentType("application/json")
                    .content("{\"tenant\":\"" + tenant + "\",\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                    .andReturn().getResponse();
            return response.getStatus() + " " + response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @Test
    void repeatedFailuresLockTheAccountAndPasswordChangeIssuesANewToken() throws Exception {
        Account admin = accounts.find("default", "admin");
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(admin.id);
            mvc.perform(put("/api/auth/password").contentType("application/json")
                    .content("{\"oldPassword\":\"wrong-password\",\"newPassword\":\"another-secret-1\"}"))
                    .andExpect(status().isBadRequest());
            token.verify(() -> StpUtil.logout(admin.id), never());
        }
        for (int i = 0; i < 4; i++)
            org.junit.jupiter.api.Assertions.assertTrue(login("default", "admin", "wrong-password").contains("401"));
        mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"tenant\":\"default\",\"username\":\"admin\",\"password\":\"account-security-secret\"}"))
                .andExpect(status().isTooManyRequests());
        jdbc.update("DELETE FROM sys_login_guard");
        String issued = login("default", "admin", "account-security-secret");
        org.junit.jupiter.api.Assertions.assertTrue(issued.contains("issued-token"), issued);

        String hash = accounts.find("default", "admin").passwordHash;
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenAnswer(call -> accounts.find("default", "admin").id);
            token.when(StpUtil::getTokenValue).thenReturn("renewed-token");
            mvc.perform(put("/api/auth/password").contentType("application/json")
                    .content("{\"oldPassword\":\"account-security-secret\",\"newPassword\":\"short\"}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(put("/api/auth/password").contentType("application/json")
                    .content("{\"oldPassword\":\"account-security-secret\",\"newPassword\":\"brand-new-secret-2\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").value("renewed-token"));
            token.verify(() -> StpUtil.logout(admin.id));
        }
        org.junit.jupiter.api.Assertions.assertNotEquals(hash, accounts.find("default", "admin").passwordHash);
        org.junit.jupiter.api.Assertions.assertTrue(
                login("default", "admin", "account-security-secret").contains("401"), "old password must stop working");
    }

    @Test
    void stoppedOrExpiredTenantRejectsLoginAndSessions() throws Exception {
        Account manager = accounts.find("default", "admin");
        jdbc.update("INSERT INTO sys_tenant (tenant_id,tenant_name,managed_by,status) VALUES ('stale','Stale Ltd',?,'DISABLED')", manager.id);
        jdbc.update("INSERT INTO sys_tenant (tenant_id,tenant_name,managed_by,expires_at) VALUES ('ended','Ended Ltd',?,1)", manager.id);
        try {
            org.junit.jupiter.api.Assertions.assertTrue(login("stale", "anyone", "whatever-password").contains("租户已停用"));
            org.junit.jupiter.api.Assertions.assertTrue(login("ended", "anyone", "whatever-password").contains("租户已到期"));
        } finally {
            jdbc.update("DELETE FROM sys_tenant WHERE tenant_id IN ('stale','ended')");
        }
    }

    @Test
    void onlineListGroupsSessionsPerAccountAndKickingRefusesTheCaller() throws Exception {
        Account admin = accounts.find("default", "admin");
        Account member = new Account();
        member.tenantId = "default"; member.username = "online-member"; member.nickname = "在线成员";
        member.passwordHash = "x"; member.roleCode = "MEMBER"; member.lastLoginAt = 1000;
        accounts.insert(member);
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(admin.id);
            token.when(() -> StpUtil.searchTokenValue("", 0, -1, false)).thenReturn(List.of("t1", "t2", "t3", "t4"));
            token.when(() -> StpUtil.getLoginIdByToken("t1")).thenReturn(admin.id);
            token.when(() -> StpUtil.getLoginIdByToken("t2")).thenReturn(member.id);
            token.when(() -> StpUtil.getLoginIdByToken("t3")).thenReturn(member.id);
            token.when(() -> StpUtil.getLoginIdByToken("t4")).thenReturn(999999L);
            token.when(() -> StpUtil.getSessionByLoginId(member.id, false)).thenReturn(null);
            mvc.perform(get("/api/system/online"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[?(@.username=='online-member')].sessions").value(2))
                    .andExpect(jsonPath("$[?(@.username=='online-member')].canKick").value(true))
                    .andExpect(jsonPath("$[?(@.username=='admin')].canKick").value(false));
            mvc.perform(delete("/api/system/online/" + admin.id)).andExpect(status().isConflict());
            mvc.perform(delete("/api/system/online/" + member.id)).andExpect(status().isOk());
            token.verify(() -> StpUtil.logout(member.id));
        } finally {
            jdbc.update("DELETE FROM sys_user WHERE id=?", member.id);
        }
    }

    @Test
    void tenantLifecycleAndAccountLimitAreEnforced() throws Exception {
        Account manager = accounts.find("default", "admin");
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(manager.id);
            mvc.perform(post("/api/system/tenants").contentType("application/json")
                    .content("{\"tenantId\":\"capped\",\"tenantName\":\"Capped Ltd\"}")).andExpect(status().isOk());
            mvc.perform(put("/api/system/tenants/default/status").contentType("application/json")
                    .content("{\"status\":\"DISABLED\"}")).andExpect(status().isConflict());
            mvc.perform(put("/api/system/tenants/capped/plan").contentType("application/json")
                    .content("{\"maxUsers\":1}")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.maxUsers").value(1));
            mvc.perform(put("/api/system/tenants/capped/status").contentType("application/json")
                    .content("{\"status\":\"DISABLED\"}")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("DISABLED"));
            mvc.perform(put("/api/system/tenants/capped/plan").contentType("application/json")
                    .content("{\"expiresAt\":\"not-a-date\"}")).andExpect(status().isBadRequest());
            mvc.perform(put("/api/system/tenants/capped/plan").contentType("application/json")
                    .content("{\"expiresAt\":\"2999-12-31\",\"maxUsers\":1}")).andExpect(status().isOk());
            mvc.perform(put("/api/system/tenants/default/plan").contentType("application/json")
                    .content("{\"expiresAt\":\"2001-01-01\"}")).andExpect(status().isConflict());

            String body = "{\"username\":\"capped-user\",\"nickname\":\"\",\"tenantId\":\"capped\",\"role\":\"ADMIN\",\"enabled\":true,"
                    + "\"password\":\"capped-user-secret\",\"newTenantName\":null,\"department\":\"\",\"job\":\"\"}";
            mvc.perform(post("/api/system/users").contentType("application/json").content(body)).andExpect(status().isOk());
            mvc.perform(post("/api/system/users").contentType("application/json")
                    .content(body.replace("capped-user", "capped-user2"))).andExpect(status().isConflict());
        } finally {
            jdbc.update("DELETE FROM sys_user WHERE tenant_id='capped'");
            for (String table : List.of("sys_role_menu", "sys_role", "sys_menu", "sys_department", "sys_job"))
                jdbc.update("DELETE FROM " + table + " WHERE tenant_id='capped'");
            jdbc.update("DELETE FROM sys_tenant WHERE tenant_id='capped'");
        }
    }
}
