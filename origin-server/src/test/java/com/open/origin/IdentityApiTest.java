package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:identity-api;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=identity-api-test-secret"
})
@AutoConfigureMockMvc
class IdentityApiTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;

    @Test
    void loginValidatesAndReturnsTopLevelToken() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"tenant\":\"default\",\"username\":\"admin\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"tenant\":\"default\",\"username\":\"admin\"}"))
                .andExpect(status().isBadRequest());

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getTokenValue).thenReturn("test-token");
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"tenant\":\"default\",\"username\":\"admin\",\"password\":\"identity-api-test-secret\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.token").value("test-token"))
                    .andExpect(jsonPath("$.tenant").value("default"))
                    .andExpect(jsonPath("$.username").value("admin"))
                    .andExpect(jsonPath("$.data").doesNotExist());
            session.verify(() -> StpUtil.login(accounts.find("default", "admin").id));
        }
    }

    @Test
    void directoryIsTenantScopedAndRequiresPermission() throws Exception {
        Account otherTenant = new Account();
        otherTenant.tenantId = "other";
        otherTenant.username = "admin";
        otherTenant.passwordHash = "must-not-be-returned";
        otherTenant.roleCode = "ADMIN";
        accounts.insert(otherTenant);
        Account member = new Account();
        member.tenantId = "default";
        member.username = "member";
        member.passwordHash = "must-not-be-returned";
        member.roleCode = "MEMBER";
        accounts.insert(member);

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(accounts.find("default", "admin").id);
            mvc.perform(get("/api/system/users?tenantId=other")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].id").isString())
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("must-not-be-returned"))));

            session.when(StpUtil::getLoginIdAsLong).thenReturn(member.id);
            mvc.perform(get("/api/system/users")).andExpect(status().isForbidden());

            session.when(StpUtil::getLoginIdAsLong).thenReturn(0L);
            mvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk()).andExpect(content().string(""));
            session.verify(StpUtil::logout);
            mvc.perform(get("/api/system/users")).andExpect(status().isUnauthorized());
        }
    }
}
