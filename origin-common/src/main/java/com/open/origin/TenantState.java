package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

/** A tenant is usable while enabled and before its expiry; sessions of an unusable tenant end immediately. */
@Component
public class TenantState {
    private final JdbcTemplate jdbc;

    public TenantState(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record State(String status, Long expiresAt) {}

    public State find(String tenant) {
        List<State> states = jdbc.query("SELECT status, expires_at FROM sys_tenant WHERE tenant_id=?",
                (rs, i) -> new State(rs.getString(1), (Long) rs.getObject(2)), tenant);
        return states.isEmpty() ? null : states.getFirst();
    }

    public void requireUsable(String tenant) {
        State state = find(tenant);
        if (state == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "租户、用户名或密码错误");
        if (!"ENABLED".equals(state.status())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "租户已停用，请联系管理员");
        if (state.expiresAt() != null && state.expiresAt() <= System.currentTimeMillis())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "租户已到期，请联系管理员续期");
    }

    @Configuration
    public static class Registration {
        @Bean
        FilterRegistrationBean<Filter> tenantStateFilter(TenantState state, AccountMapper accounts) {
            FilterRegistrationBean<Filter> bean = new FilterRegistrationBean<>(new TenantStateFilter(state, accounts));
            bean.setUrlPatterns(List.of("/api/*"));
            bean.setOrder(0);
            return bean;
        }
    }

    /** Runs before every API call: a token whose tenant is stopped or expired is revoked and gets 403. */
    public static class TenantStateFilter implements Filter {
        private final TenantState state;
        private final AccountMapper accounts;

        TenantStateFilter(TenantState state, AccountMapper accounts) { this.state = state; this.accounts = accounts; }

        @Override
        public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            HttpServletRequest req = (HttpServletRequest) request;
            HttpServletResponse res = (HttpServletResponse) response;
            Object loginId = null;
            try { loginId = StpUtil.getLoginIdDefaultNull(); } catch (RuntimeException ignored) { /* anonymous request */ }
            if (loginId != null) {
                Account actor = accounts.selectById(Long.valueOf(loginId.toString()));
                if (actor != null) {
                    var status = state.find(actor.tenantId);
                    if (status != null) try {
                        state.requireUsable(actor.tenantId);
                    } catch (ResponseStatusException denied) {
                        try { StpUtil.logout(loginId); } catch (RuntimeException ignored) { /* the token is rejected anyway */ }
                        res.setStatus(denied.getStatusCode().value());
                        res.setContentType("application/json;charset=UTF-8");
                        res.getWriter().write("{\"message\":\"" + denied.getReason() + "\"}");
                        return;
                    }
                }
            }
            chain.doFilter(request, response);
        }
    }
}
