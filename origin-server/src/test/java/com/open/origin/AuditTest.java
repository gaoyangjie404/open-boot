package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:audit;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=audit-test-secret"
})
@AutoConfigureMockMvc
class AuditTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    private static final String ROOT = "/api/system/audit/";

    @Test
    void auditBoundaries() throws Exception {
        var admin = accounts.find("default", "admin");
        var other = new Account();
        other.username = "=formula";
        other.tenantId = "other";
        other.passwordHash = admin.passwordHash;
        other.roleCode = "ADMIN";
        accounts.insert(other);
        try (var session = mockStatic(StpUtil.class)) {
            for (String tenant : new String[]{"default","other","default"}) {
                mvc.perform(post("/api/auth/login").contentType("application/json")
                        .header("User-Agent", "Chrome/private-test").header("origin-token", "token-private")
                        .content(json.writeValueAsString(java.util.Map.of("tenant", tenant, "username",
                                tenant.equals("other") ? other.username : admin.username, "password", "wrong-private"))))
                    .andExpect(status().isUnauthorized()).andExpect(header().exists("X-Request-Id"));
            }
            var stored = db.queryForList("SELECT * FROM sys_audit_event").toString();
            assertFalse(stored.contains("private"));
            assertFalse(stored.contains(admin.passwordHash));
            session.when(StpUtil::getLoginIdAsLong).thenReturn(admin.id);
            session.when(StpUtil::getLoginIdDefaultNull).thenReturn(admin.id);
            mvc.perform(get(ROOT+"logins?tenantId=other&result=failure&username=admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.failures").value(2)).andExpect(jsonPath("$.items[0].status").value(401))
                .andExpect(content().string(not(containsString("formula"))));
            mvc.perform(get(ROOT+"logins/export?tenantId=other")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("formula"))));
            var first = mvc.perform(get(ROOT+"operations?size=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2)).andReturn();
            var snapshot = json.readTree(first.getResponse().getContentAsString()).get("snapshot").asText();
            mvc.perform(get(ROOT+"operations?size=1&page=2&snapshot="+snapshot))
                .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items.length()").value(1));
            mvc.perform(get(ROOT+"logins?from=12&until=2")).andExpect(status().isBadRequest());
            mvc.perform(get(ROOT+"logins?size=101")).andExpect(status().isBadRequest());
            session.when(StpUtil::getLoginIdAsLong).thenReturn(other.id);
            session.when(StpUtil::getLoginIdDefaultNull).thenReturn(other.id);
            mvc.perform(get(ROOT+"logins/export")).andExpect(status().isOk())
                .andExpect(content().string(containsString("'=formula")));
            other.roleCode = "MEMBER";
            accounts.updateById(other);
            mvc.perform(get(ROOT+"operations")).andExpect(status().isForbidden());
            mvc.perform(get(ROOT+"logins/export")).andExpect(status().isForbidden());
        }
    }
}
