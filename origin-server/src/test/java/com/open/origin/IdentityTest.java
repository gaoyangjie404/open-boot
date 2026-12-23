package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.dao.DuplicateKeyException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:origin;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
    "ORIGIN_ADMIN_PASSWORD=local-test-secret"
})
class IdentityTest {
    @Autowired AccountMapper accounts;
    @Autowired UserController users;
    @Autowired AuthController auth;

    @Test
    void simultaneousFirstStart() {
        var mapper = mock(AccountMapper.class);
        when(mapper.find("default", "admin")).thenReturn(null, new Account());
        when(mapper.insert(any(Account.class))).thenThrow(new DuplicateKeyException("race"));
        assertDoesNotThrow(() -> new AuthController(mapper, mock(LoginSessionService.class),
                mock(LoginGuard.class), mock(TenantState.class)).bootstrap("local-test-secret").run(null));
        verify(mapper).insert(any(Account.class));
    }

    @Test
    void tenantAndRoleBoundaries() throws Exception {
        var admin = accounts.find("default", "admin");
        auth.bootstrap("different-secret").run(null);
        assertEquals(admin.passwordHash, accounts.find("default", "admin").passwordHash);
        var other = new Account();
        other.username = "admin";
        other.tenantId = "other";
        other.passwordHash = admin.passwordHash;
        other.roleCode = "MEMBER";
        accounts.insert(other);
        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getLoginIdAsLong).thenReturn(admin.id);
            assertEquals(1, users.users().size());
            assertEquals(admin.id.toString(), users.users().getFirst().id());
            session.when(StpUtil::getLoginIdAsLong).thenReturn(other.id);
            assertEquals(403, assertThrows(ResponseStatusException.class, users::users).getStatusCode().value());
        }
    }
}
