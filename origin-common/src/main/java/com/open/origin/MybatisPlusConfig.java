package com.open.origin;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Configures the MyBatis-Plus pagination dialect based on the selected database type. */
@Configuration
public class MybatisPlusConfig {
    private static final Logger log = LoggerFactory.getLogger(MybatisPlusConfig.class);

    @Value("${origin.database.type:mysql}")
    private String dbType;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        DbType type = switch (dbType.toLowerCase()) {
            case "mysql" -> DbType.MYSQL;
            case "postgresql", "postgres" -> DbType.POSTGRE_SQL;
            default -> throw new IllegalArgumentException("不支持的数据库类型: " + dbType);
        };
        log.info("MyBatis-Plus pagination dialect: {}", type);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(type);
        pagination.setMaxLimit(500L);
        pagination.setOptimizeJoin(true);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
