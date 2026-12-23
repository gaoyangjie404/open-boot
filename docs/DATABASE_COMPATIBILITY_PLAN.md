# 数据库兼容性改造计划

> 日期：2026-12-23 | 按文件划分 | 区分必须修改、建议修改、暂时不修改

## 必须修改

| 文件 | 当前问题 | 改造方案 | 风险 |
|------|---------|---------|------|
| origin-common/pom.xml | 缺少 PostgreSQL 驱动 | 引入 postgresql 依赖 | 低：仅加依赖 |
| origin-auth/pom.xml | Flyway 不认识 PG | 加 flyway-database-postgresql | 低 |
| origin-data.yml | 单一 MySQL 配置 | 加 DB_TYPE、HikariCP、flyway locations | 低 |
| MybatisPlusConfig.java | 不存在 | 新建：按 DB_TYPE 切换分页方言 | 低 |
| compose.yaml | 只有 MySQL | 加 PostgreSQL 服务 | 低：端口独立 |
| db/migration/mysql/V1-V10 | MySQL 专有语法 | 保留不动 | 无 |
| db/migration/postgresql/V1-V10 | 不存在 | 新建：PG 等价语法 | 中：需测试 |
| UserManagementService.java | LOCATE() | POSITION() | 低：标准 SQL |
| TenantManagementService.java | LOCATE() | POSITION() | 低 |
| AuditService.java | LOCATE() | POSITION() | 低 |
| OnlineUserService.java | LOCATE() | POSITION() | 低 |
| NoticeService.java | DATE_FORMAT() | CAST(x AS CHAR) | 低 |
| LoginGuard.java | IF() 函数 | Java 代码先查再改 | 低 |
| 11 个测试文件 | MODE=MySQL | MODE=PostgreSQL + flyway locations | 低 |

## 建议修改

| 文件 | 当前问题 | 改造方案 | 风险 |
|------|---------|---------|------|
| application-mysql.yml | 不存在 | 新建：flyway locations=mysql | 低 |
| application-postgresql.yml | 不存在 | 新建：flyway locations=postgresql | 低 |

## 暂时不修改

| 文件 | 原因 |
|------|------|
| Account.java | 字段类型两库兼容，BOOLEAN/VARCHAR/BIGINT 通用 |
| AccountMapper.java | BaseMapper 通用 CRUD 不涉及方言 |
| AccessService.java | SQL 已用标准语法（POSITION 已替换） |
| OrganizationService.java | SQL 已用标准语法 |
| DashboardService.java | SQL 已用标准语法 |
| MonitorService.java | SQL 已用标准语法 |
| AiService.java | SQL 已用标准语法 |
| AiKnowledgeMapper.java | BaseMapper 通用 CRUD |
| ProfileController.java | 无 SQL |
| OnlineUserService.java | 已改 POSITION |

## 实施阶段

| 阶段 | 内容 | 状态 |
|------|------|------|
| 第一阶段 | 项目全面分析 | ✅ 完成 |
| 第二阶段 | 改造计划 | ✅ 本文件 |
| 第三阶段 | 基础设施改造（依赖、配置、MybatisPlusConfig） | ✅ 完成 |
| 第四阶段 | SQL 和数据结构改造 | ✅ 完成 |
| 第五阶段 | 测试 | ✅ 29 项通过 |
| 第六阶段 | 最终交付报告 | ✅ 见 DATABASE_COMPATIBILITY_REPORT.md |
