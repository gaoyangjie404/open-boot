package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:users;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=users-test-secret"
})
@AutoConfigureMockMvc
class UserManagementTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountMapper accounts;
    @Autowired JdbcTemplate jdbc;
    static final String BASE = "/api/system/users";

    private ObjectNode form(String tenant, String username) {
        return json.createObjectNode().put("tenantId",tenant).put("username",username).put("nickname","测试")
                .put("role","MEMBER").put("enabled", true).put("password","mock-only-123456");
    }

    private JsonNode create(ObjectNode form) throws Exception {
        var response = mvc.perform(post(BASE).contentType("application/json").content(form.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").isString())
                .andExpect(content().string(not(containsString("password")))).andReturn();
        return json.readTree(response.getResponse().getContentAsByteArray());
    }

    @Test
    void lifecycle() throws Exception {
        long admin = accounts.find("default","admin").id;
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(admin);
            var alice = form("default","alice");
            String id = create(alice).get("id").asText();
            mvc.perform(post(BASE).contentType("application/json").content(alice.toString())).andExpect(status().isConflict());
            mvc.perform(get(BASE+"/page?keyword=alice&size=1")).andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(id));
            mvc.perform(get(BASE)).andExpect(jsonPath("$[0].tenantId").doesNotExist())
                    .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
            mvc.perform(delete(BASE+"/"+admin+"?revision=0")).andExpect(status().isForbidden());
            alice.remove("password");
            alice.put("enabled",false).put("revision",0);
            mvc.perform(put(BASE+"/"+id).contentType("application/json").content(alice.toString()))
                    .andExpect(jsonPath("$.enabled").value(false));
            mvc.perform(put(BASE+"/"+id).contentType("application/json").content(alice.toString()))
                    .andExpect(status().isConflict());
            mvc.perform(post("/api/auth/login").contentType("application/json")
                    .content("{\"tenant\":\"default\",\"username\":\"alice\",\"password\":\"mock-only-123456\"}"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(put(BASE+"/"+id+"/password").contentType("application/json")
                    .content("{\"revision\":1,\"password\":\"another-test-password\"}")).andExpect(status().isOk());
            mvc.perform(delete(BASE+"/"+id+"?revision=2")).andExpect(status().isOk());
            mvc.perform(get(BASE+"/"+id)).andExpect(status().isNotFound());
            assertNull(accounts.find("default","alice"));
            session.verify(() -> StpUtil.logout(Long.valueOf(id)),times(3));
            assertNotEquals(id, create(form("default","alice")).get("id").asText());
        }
    }

    @Test
    void tenantBindingsAndIsolation() throws Exception {
        long admin = accounts.find("default","admin").id;
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(admin);
            var initial = form("acme","owner").put("newTenantName","测试企业").put("role","ADMIN");
            mvc.perform(post(BASE).contentType("application/json").content(initial.deepCopy().put("password","short").toString()))
                    .andExpect(status().isBadRequest());
            assertNull(accounts.knownTenant("acme"));
            long owner = create(initial).get("id").asLong();
            mvc.perform(delete(BASE+"/"+owner+"?revision=0")).andExpect(status().isConflict());
            var bob = form("default","bob");
            String id = create(bob).get("id").asText();
            bob.remove("password");
            bob.put("tenantId","acme").put("revision",0);
            mvc.perform(put(BASE+"/"+id).contentType("application/json").content(bob.toString()))
                    .andExpect(jsonPath("$.tenantId").value("acme"));
            assertNull(accounts.find("default","bob"));
            create(form("default","bob"));
            session.when(StpUtil::getLoginIdAsLong).thenReturn(owner);
            mvc.perform(get(BASE+"/scope")).andExpect(jsonPath("$.tenants.length()").value(1))
                    .andExpect(jsonPath("$.canCreateTenant").value(false));
            mvc.perform(get(BASE+"/page?tenantId=default")).andExpect(status().isForbidden());
            mvc.perform(get(BASE+"/"+admin)).andExpect(status().isNotFound());
            mvc.perform(delete(BASE+"/"+admin+"?revision=0")).andExpect(status().isNotFound());
            mvc.perform(post(BASE).contentType("application/json").content(form("default","invalid").toString()))
                    .andExpect(status().isForbidden());
            mvc.perform(put(BASE+"/"+id).contentType("application/json")
                    .content(bob.put("tenantId","default").put("revision",1).toString())).andExpect(status().isForbidden());
            session.when(StpUtil::getLoginIdAsLong).thenReturn(Long.valueOf(id));
            mvc.perform(get(BASE+"/page")).andExpect(status().isForbidden());
            assertFalse(jdbc.queryForList("SELECT * FROM sys_audit_event").toString().contains("mock-only"));
        }
    }
}
