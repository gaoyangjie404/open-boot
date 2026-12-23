package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:organization;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=org-test-secret"
})
@AutoConfigureMockMvc
class OrganizationTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired ObjectMapper json;
    private static final String ORG = "/api/system/organization/";
    private static final String USERS = "/api/system/users";

    private ObjectNode item(String code) {
        return json.createObjectNode().put("name",code).put("code",code).put("enabled",true);
    }
    private void add(String kind,ObjectNode data) throws Exception {
        mvc.perform(post(ORG+kind).contentType("application/json").content(data.toString())).andExpect(status().isOk());
    }
    private ObjectNode user(String name) {
        return json.createObjectNode().put("username",name).put("nickname","").put("password","org-test-only-pass")
                .put("tenantId","default").put("enabled",true).put("role","MEMBER");
    }
    private JsonNode create(ObjectNode data) throws Exception {
        var res = mvc.perform(post(USERS).contentType("application/json").content(data.toString())).andExpect(status().isOk());
        return json.readTree(res.andReturn().getResponse().getContentAsByteArray());
    }

    @Test
    void delegatedPermissionsAndLiveRevocation() throws Exception {
        long root = accounts.find("default","admin").id;
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(root);
            add("departments",item("SALES"));
            add("jobs",item("SALES_REP"));
            add("menus",item("help").put("groupName","指南"));
            var role = item("REPORT").put("dataScope","DEPARTMENT");
            role.putArray("menus").add("users").add("jobs").add("logins").add("help");
            role.putArray("writes").add("jobs");
            add("roles",role);
            var reporter = create(user("reporter").put("role","REPORT").put("department","SALES").put("job","SALES_REP"));
            create(user("team").put("department","SALES"));
            mvc.perform(delete(ORG+"roles/REPORT?revision=0")).andExpect(status().isConflict());
            mvc.perform(delete(ORG+"jobs/SALES_REP?revision=0")).andExpect(status().isConflict());
            mvc.perform(delete(ORG+"menus/help?revision=0")).andExpect(status().isConflict());
            long id = reporter.get("id").asLong();
            session.when(StpUtil::getLoginIdAsLong).thenReturn(id);
            mvc.perform(get("/api/system/access")).andExpect(status().isOk()).andExpect(jsonPath("$.menus.length()").value(5));
            mvc.perform(get(USERS)).andExpect(jsonPath("$.length()").value(2));
            mvc.perform(get(USERS+"/page?job=SALES_REP")).andExpect(jsonPath("$.total").value(1));
            mvc.perform(get(USERS+"/"+root)).andExpect(status().isNotFound());
            mvc.perform(post(USERS).contentType("application/json").content(user("blocked").toString())).andExpect(status().isForbidden());
            mvc.perform(get("/api/system/audit/logins")).andExpect(status().isOk());
            mvc.perform(get("/api/system/audit/logins/export")).andExpect(status().isForbidden());
            add("jobs",item("HELPER"));
            mvc.perform(get(ORG+"roles")).andExpect(status().isForbidden());
            session.when(StpUtil::getLoginIdAsLong).thenReturn(root);
            role.putArray("menus");
            role.putArray("writes");
            mvc.perform(put(ORG+"roles/REPORT").contentType("application/json").content(role.toString())).andExpect(status().isOk());
            mvc.perform(put(ORG+"roles/REPORT").contentType("application/json").content(role.toString())).andExpect(status().isConflict());
            session.when(StpUtil::getLoginIdAsLong).thenReturn(id);
            mvc.perform(get(USERS)).andExpect(status().isForbidden());
            mvc.perform(get(ORG+"jobs")).andExpect(status().isForbidden());
            mvc.perform(get("/api/system/access")).andExpect(jsonPath("$.menus.length()").value(1));
        }
    }

    @Test
    void hierarchyAndTenantTransfer() throws Exception {
        try (var session = mockStatic(StpUtil.class)) {
            long root = accounts.find("default","admin").id;
            session.when(StpUtil::getLoginIdAsLong).thenReturn(root);
            add("departments",item("IT"));
            mvc.perform(put(ORG+"departments/IT").contentType("application/json")
                    .content(item("IT").put("parent","it").toString())).andExpect(status().isBadRequest());
            add("departments",item("OPS").put("parent","IT"));
            mvc.perform(put(ORG+"departments/IT").contentType("application/json")
                    .content(item("IT").put("parent","OPS").toString())).andExpect(status().isBadRequest());
            mvc.perform(delete(ORG+"departments/IT?revision=0")).andExpect(status().isConflict());
            mvc.perform(delete(ORG+"menus/menus?revision=0")).andExpect(status().isConflict());
            add("jobs",item("TECH"));
            long owner = create(user("lead").put("tenantId","isolated").put("newTenantName","租户二").put("role","ADMIN")).get("id").asLong();
            var worker = user("worker").put("department","OPS").put("job","TECH");
            String id = create(worker).get("id").asText();
            worker.remove("password");
            worker.put("tenantId","isolated").put("revision",0);
            mvc.perform(put(USERS+"/"+id).contentType("application/json").content(worker.toString())).andExpect(status().isBadRequest());
            worker.remove("department");
            worker.remove("job");
            mvc.perform(put(USERS+"/"+id).contentType("application/json").content(worker.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.department").value("")).andExpect(jsonPath("$.job").value(""));
            session.when(StpUtil::getLoginIdAsLong).thenReturn(owner);
            mvc.perform(get(ORG+"departments")).andExpect(jsonPath("$.length()").value(0));
            mvc.perform(get(ORG+"roles")).andExpect(jsonPath("$.length()").value(2));
            mvc.perform(get(USERS+"/options?tenantId=default")).andExpect(status().isForbidden());
            add("jobs",item("TECH"));
            mvc.perform(delete(ORG+"jobs/TECH?revision=0")).andExpect(status().isOk());
            session.when(StpUtil::getLoginIdAsLong).thenReturn(root);
            mvc.perform(get(ORG+"jobs")).andExpect(jsonPath("$[?(@.code=='TECH')]").isNotEmpty());
        }
    }
}
