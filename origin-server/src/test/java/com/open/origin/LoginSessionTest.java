package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:login-session;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
        "ORIGIN_ADMIN_PASSWORD=login-session-test-secret"
})
class LoginSessionTest {
    @Autowired AccountMapper accounts;
    @Autowired LoginSessionService sessions;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void rejectsCredentialsVerifiedBeforePasswordResetOrTenantMove() {
        Account snapshot = accounts.find("default", "admin");
        try (var token = mockStatic(StpUtil.class)) {
            jdbc.update("UPDATE sys_user SET revision=revision+1,password_hash=? WHERE id=?", "changed", snapshot.id);
            assertEquals(401, assertThrows(ResponseStatusException.class, () -> sessions.issue(snapshot, "", "")).getStatusCode().value());
            Account beforeMove = accounts.find("default", "admin");
            jdbc.update("UPDATE sys_user SET tenant_id='moved' WHERE id=?", snapshot.id);
            assertEquals(401, assertThrows(ResponseStatusException.class, () -> sessions.issue(beforeMove, "", "")).getStatusCode().value());
            jdbc.update("UPDATE sys_user SET tenant_id='default' WHERE id=?", snapshot.id);
            token.verifyNoInteractions();
        }
    }

    @Test
    void membershipChangeWaitsUntilTokenIssuanceAndThenRevokesIt() throws Exception {
        Account snapshot = accounts.find("default", "admin");
        var issuing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var changing = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var login = executor.submit(() -> {
                try (var token = mockStatic(StpUtil.class)) {
                    token.when(() -> StpUtil.login(snapshot.id)).thenAnswer(call -> {
                        issuing.countDown();
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                        return null;
                    });
                    token.when(StpUtil::getTokenValue).thenReturn("test-token");
                    return sessions.issue(snapshot, "", "");
                }
            });
            try {
                assertTrue(issuing.await(5, TimeUnit.SECONDS));
                var change = executor.submit(() -> {
                    try (var token = mockStatic(StpUtil.class)) {
                        new TransactionTemplate(transactions).executeWithoutResult(status -> {
                            changing.countDown();
                            jdbc.update("UPDATE sys_user SET revision=revision+1 WHERE id=?", snapshot.id);
                            StpUtil.logout(snapshot.id);
                        });
                        token.verify(() -> StpUtil.logout(snapshot.id));
                    }
                });
                assertTrue(changing.await(5, TimeUnit.SECONDS));
                assertThrows(java.util.concurrent.TimeoutException.class, () -> change.get(200, TimeUnit.MILLISECONDS));
                release.countDown();
                assertEquals("test-token", login.get(5, TimeUnit.SECONDS).get("token"));
                change.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
    }
}
