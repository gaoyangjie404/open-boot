package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;

import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:ai-auth;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=ai-auth-test-secret"
})
@AutoConfigureMockMvc
@Import(AiTestConfig.class)
class AiAuthorizationTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void errorResponsesStayJsonForStreamClients() throws Exception {
        mvc.perform(post("/api/ai/chat").contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"message\":\"hi\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void requestShapeErrorsKeepTheirClientStatusAndJsonBody() throws Exception {
        mvc.perform(multipart("/api/ai/knowledge/upload").param("other", "value"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").exists());
        mvc.perform(post("/api/ai/chat").contentType(MediaType.APPLICATION_XML).content("<message>hi</message>"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.message").exists());
        mvc.perform(post("/api/ai/chat").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_XML)
                        .content("{\"message\":\"hi\"}"))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void knowledgeMaintenanceRequiresWriteGrant() throws Exception {
        jdbc.update("INSERT INTO sys_role(tenant_id,code,name,sort_order) VALUES ('default','AI_VIEWER','AI viewer',20)");
        jdbc.update("INSERT INTO sys_role_menu(tenant_id,role_code,menu_code,can_write) VALUES ('default','AI_VIEWER','ai-chat',FALSE)");
        Account member = new Account();
        member.tenantId = "default";
        member.username = "ai-viewer";
        member.passwordHash = "not-used";
        member.roleCode = "AI_VIEWER";
        accounts.insert(member);

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(member.id);
            mvc.perform(get("/api/ai/knowledge")).andExpect(status().isOk());
            mvc.perform(post("/api/ai/knowledge").contentType("application/json")
                    .content("{\"title\":\"FAQ\",\"content\":\"Answer\"}"))
                    .andExpect(status().isForbidden());

            jdbc.update("UPDATE sys_role_menu SET can_write=TRUE WHERE tenant_id='default' AND role_code='AI_VIEWER' AND menu_code='ai-chat'");
            mvc.perform(post("/api/ai/knowledge").contentType("application/json")
                    .content("{\"title\":\"FAQ\",\"content\":\"Answer\"}"))
                    .andExpect(status().isOk());
        }
    }
}
