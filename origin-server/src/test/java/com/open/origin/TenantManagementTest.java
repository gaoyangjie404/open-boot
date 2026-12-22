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

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:tenants;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=tenant-test-secret"
})
@AutoConfigureMockMvc
class TenantManagementTest {
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired JdbcTemplate jdbc;

    private Account account(String tenant, String username, boolean enabled, boolean deleted) {
        var account = new Account();
        account.tenantId = tenant;
        account.username = username;
        account.nickname = "";
        account.passwordHash = "test-hash";
        account.roleCode = "MEMBER";
        account.enabled = enabled;
        account.deleted = deleted;
        accounts.insert(account);
        return account;
    }

    @Test
    void listsOnlyManageableTenantsWithSearchPagingAndCounts() throws Exception {
        Account manager = accounts.find("default", "admin");
        jdbc.update("INSERT INTO sys_tenant (tenant_id,tenant_name,managed_by) VALUES ('acme','Acme Ltd',?)", manager.id);
        jdbc.update("INSERT INTO sys_tenant (tenant_id,tenant_name,managed_by) VALUES ('outside','Outside Ltd',?)", 999999L);
        account("acme", "acme-admin", true, false);
        account("acme", "acme-member", false, false);
        account("acme", "removed", true, true);
        account("outside", "outside-admin", true, false);

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(manager.id);
            mvc.perform(get("/api/system/tenants/page?size=1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(2))
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value("default"))
                    .andExpect(jsonPath("$.items[0].current").value(true));
            mvc.perform(get("/api/system/tenants/page?keyword=Acme"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].id").value("acme"))
                    .andExpect(jsonPath("$.items[0].name").value("Acme Ltd"))
                    .andExpect(jsonPath("$.items[0].userCount").value(2))
                    .andExpect(jsonPath("$.items[0].enabledUserCount").value(1))
                    .andExpect(jsonPath("$.items[0].managed").value(true));

            Account ordinaryAdmin = account("default", "ordinary-admin", true, false);
            ordinaryAdmin.roleCode = "ADMIN";
            accounts.updateById(ordinaryAdmin);
            session.when(StpUtil::getLoginIdAsLong).thenReturn(ordinaryAdmin.id);
            mvc.perform(get("/api/system/tenants/page"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].id").value("default"));
            mvc.perform(get("/api/system/tenants/page?keyword=Acme"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0));
            mvc.perform(get("/api/system/tenants/page?size=101")).andExpect(status().isBadRequest());
        }
    }
}
