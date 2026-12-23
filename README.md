# Origin · 起源

个人 Java 脚手架和企业后台的首个可运行版本。根包 `com.open.origin`。详见[架构设计](docs/架构设计.md)。

## 技术架构

```
┌────────────────────────────────────────────────────────────────┐
│ 浏览器 open-vue (Vue 3 + TS + Element Plus, 5173)              │
│   会话存 sessionStorage；请求带 origin-token；SSE 流式读聊天       │
└───────────────┬────────────────────────────────────────────────┘
                │ /api/**  (Vite 代理或网关)
┌───────────────▼───────────────────────────────────────────────┐
│ origin-gateway (WebFlux, 18090)  静态转发 auth/system/ai       │
└───────┬───────────────────────────────────────┬───────────────┘
        │ 单体模式                              │ 微服务模式
┌───────▼───────────────┐         ┌─────────────▼──────────────┐
│ origin-server (18080) │         │ auth 18081 / system 18082  │
│  组装 auth+system+ai  │         │ / ai 18083，-exec.jar 启动 │
└──┬────────┬───────────┘         └─────────────┬──────────────┘
   │        │                                   │
   │   ┌────▼──────────────────────────────────▼────┐
   │   │ origin-common：ApiErrors、Audited、AuditTrail│
   │   └────┬───────────────────────────────────┬────┘
   │        │                                   │
┌──▼────────▼──────────┐              ┌─────────▼──────────────┐
│ origin-auth          │              │ origin-system          │
│ 登录/退出、Flyway 迁移│              │ 用户/租户/组织/通知/审计│
│ Sa-Token 会话        │              │ 看板/监控/在线用户       │
├──────────────────────┤              ├────────────────────────┤
│ origin-ai            │              │ origin-ai              │
│ Spring AI 1.1.8 RAG  │              │ 向量库 Redis Stack     │
│ Responses SSE 流式   │              │ 人工客服 WebSocket      │
└──────────────────────┘              └────────────────────────┘
        │                │
   ┌────▼────┐     ┌─────▼──────┐
   │ MySQL   │     │ Redis Stack │
   │ 23386   │     │ 16379(向量) │
   └─────────┘     └────────────┘
```

- 后端基线：JDK 21、Maven Wrapper 3.9.11、Spring Boot 3.5.16、Spring Cloud 2025.0.3、MyBatis-Plus 3.5.19、Sa-Token 1.46.0、Spring AI 1.1.8（BOM 管理）。
- 分层约定：Controller 负责参数校验与响应，Service 负责业务规则与事务，Mapper 负责持久化；共用能力在 common，业务模块不反向依赖启动器，网关保持 WebFlux 边界。
- 统一错误：所有异常经 [ApiErrors](origin-common/src/main/java/com/open/origin/ApiErrors.java) 返回带顶层 `message` 的 JSON——400 参数/上传、401 未登录、405 方法、404 不存在、409 冲突/锁、415 媒体类型、406 响应类型、500 其余；流式请求（Accept: text/event-stream）同样适用，500 只记请求 ID 与堆栈。
- Sa-Token 超时 7200 秒，关闭 Cookie 与请求体读令牌；前端会话存 sessionStorage，刷新保持登录、关闭标签页失效。两种模式共享 Redis，可跨入口注销同一令牌。

| 入口 | 地址或端口 | 职责 |
| --- | --- | --- |
| open-vue | http://127.0.0.1:5173 | 管理后台前端 |
| origin-server | 18080 | 单体入口，组装 auth、system 和 ai |
| origin-auth | 18081 | 登录、退出、数据库迁移，独立服务入口 |
| origin-system | 18082 | 用户、租户、组织、通知、审计、看板、监控，独立服务入口 |
| origin-ai | 18083 | AI 客服、知识库 RAG、人工客服，独立服务入口 |
| origin-gateway | 18090 | 微服务 API 入口 |
| Docker Compose | MySQL 23386 / Redis 16379 | 仅绑定回环地址 |

## Windows 本地启动

需要 JDK 21、Docker Compose、Node.js 22.12+ 和 npm。在后端目录 `open` 的 PowerShell 执行。下面的 JDK 路径按本机填写，切换仅影响当前终端。

```powershell
Set-ExecutionPolicy -Scope Process Bypass
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.11'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
. .\init-local.ps1
docker compose up -d
.\mvnw.cmd clean verify
java -jar origin-server/target/origin-server-1.0.0-SNAPSHOT.jar
```

本机直连 `api.jina.ai` 等外部 AI 服务会超时；若 `.env` 配置了独立 embedding 或聊天服务，后端需带代理启动，否则启动阶段会卡在 embedding 重试：

```powershell
java -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7890 `
     -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7890 `
     -Dhttp.nonProxyHosts="localhost|127.0.0.1" `
     -jar origin-server/target/origin-server-1.0.0-SNAPSHOT.jar
```

首次启动等待 MySQL 初始化完成，Flyway 自动建表（当前 V1–V8）。init-local.ps1 首次生成根目录 `.env`，之后读取该文件。只在本地查看 `ORIGIN_ADMIN_PASSWORD`，租户代码 `default`，用户名 `admin`；不要提交或分享 `.env`。初始管理员只在 default 租户从未创建过任何账号时建立（含已删除），之后带该变量重启也不会重建；已有账号不会因环境变量变化重置密码。

另开终端，从后端目录 `open` 切换到同级前端目录。

```powershell
cd ../open-vue
npm.cmd ci
npm.cmd run build
npm.cmd run dev -- --host 127.0.0.1
```

打开 http://127.0.0.1:5173 。前端构建产物位于 `open-vue/dist`，独立部署时需反代 `/api` 到对应后端。

## 微服务模式

沿用上面的构建结果和数据库。分别在四个终端中设置相同的 JDK 环境并执行 `. .\init-local.ps1`，再各执行一条启动命令，优先启动认证服务。AI 服务没有配置模型密钥时仍可启动，但实际聊天和向量索引需要 `OPENAI_API_KEY` 及支持向量搜索的 Redis Stack。

```powershell
java -jar origin-auth/target/origin-auth-1.0.0-SNAPSHOT-exec.jar
java -jar origin-system/target/origin-system-1.0.0-SNAPSHOT-exec.jar
java -jar origin-ai/target/origin-ai-1.0.0-SNAPSHOT-exec.jar
java -jar origin-gateway/target/origin-gateway-1.0.0-SNAPSHOT.jar
```

前端启动前设置 `$env:ORIGIN_API='http://127.0.0.1:18090'`。两个模式同时运行时，在后端目录 `open` 执行 `.\smoke.ps1` 验证跨模式登录、访问、退出及旧令牌失效。脚本适用于本地初始管理员未改密的环境。

## 功能总览

| 模块 | 已实现 | 入口 |
| --- | --- | --- |
| 数据看板 | 汇总用户/角色、租户、今日登录与失败、服务健康、缓存命中率、AI 概况、最近通知 | dashboard |
| 用户管理 | 分页检索、详情、新增、编辑、启停、改绑、重置密码、逻辑删除 | users |
| 租户管理 | 列表、当前租户详情、新建、改名、删除、启停、套餐（到期时间与账号上限） | tenants / tenant |
| 组织授权 | 角色、菜单、部门、岗位与授权联动，数据范围 ALL/DEPARTMENT/SELF | roles/menus/departments/jobs |
| 通知公告 | 发布（全员/角色/部门/指定用户）、撤回、撤回确认 | notices |
| 消息中心 | 收件箱分页、类型筛选、只看未读、单条/全部已读、未读数轮询 | messages |
| 在线用户 | 在线会话列表、强制下线 | online |
| 个人中心 | 我的资料、修改昵称、修改密码（重新签发令牌） | session |
| 日志审计 | 登录/操作日志检索、CSV 导出 | logins/operations |
| 服务与缓存监控 | JVM/进程指标、MySQL/Redis 健康探测、Redis 汇总指标 | services/cache |
| AI 智能问答 | RAG 流式问答、知识库 CRUD、文件导入 | ai-chat |
| 人工客服 | 低相关度自动排队、手动转接、客服领取、WebSocket 收发 | support-chat |
| 定时任务 | Cron 任务增删改、启停、立即执行、每次执行结果与失败原因记录 | tasks |
| 接口文档 | 现有接口清单（只读） | api |

开放平台（应用/授权/统计）、数据字典、参数配置、代码生成、文件管理为规划入口，尚未接入业务接口。

## 数据看板

| 请求 | 权限与结果 |
| --- | --- |
| GET /api/system/dashboard | 已登录用户；一次聚合 users、admins、members、tenants、loginToday、loginFailuresToday、services、cache、pendingSupport、knowledge、recentNotices。各分区按菜单权限返回，无权限或依赖失败时为 null，不拖垮整页 |

## 系统管理 · 用户管理

打开 [用户管理](http://127.0.0.1:5173/#/users)。[Flyway V3](origin-auth/src/main/resources/db/migration/V3__user_management.sql) 先将已有租户代码写入 sys_tenant，再扩展 sys_user。升级时先备份身份库，优先启动认证服务或单体完成迁移，然后升级系统服务和前端。MySQL 的 DDL 不保证整体回滚，回退前应核对迁移后的新增数据。

- 普通 ADMIN 只可维护当前租户。初始 default/admin 带 tenant_manager 标记，可在新增用户时勾选"同时创建租户并开通首位管理员"。新租户与首位 ADMIN 同事务创建，managed_by 只授权创建者管理该租户的用户。创建新 ADMIN 不会赋予开户权限。
- 每个账号绑定一个租户，租户内用户名唯一。改变绑定租户属于转移，用户 ID 和密码保留，原租户下无法再登录。原审计记录不迁移。看板和审计仍以登录租户为准。
- 受保护账号包括当前登录账号及初始管理员。每个租户至少保留一个启用的管理员。修改资料、重置密码、停用、转移或删除会注销目标账号的旧会话。删除为逻辑删除，清除昵称、替换登录名与密码散列并释放用户名，不能从界面恢复。
- 密码至少 12 个字符且 UTF-8 不超过 72 字节。新增及改名允许 2 至 50 个中文、英文字母、数字、点、下划线和短横线。角色使用本租户配置。新建账号默认选中 MEMBER，初始权限只有当前会话。

以下路径统一以 /api/system/users 为前缀，使用 origin-token 请求头。原 GET 列表仍返回当前租户未删除用户的 id、username、role 数组。

| 请求 | 参数及结果 |
| --- | --- |
| GET /scope | 返回 home、canCreateTenant 和可管理租户 tenants |
| GET /options | 必传 tenantId，返回有效的 roles、departments、jobs 选项 |
| GET /page | tenantId、keyword、role、department、job、enabled、page、size，默认每页 10 条，最多 100 条。关键字匹配用户名、昵称或 ID |
| GET /{id} | 返回详情、protectedAccount、revision，不返回密码散列 |
| POST 根路径 | username、nickname（可为空串）、tenantId、role、enabled、password；创建租户时另传 newTenantName |
| PUT /{id} | 完整资料和 revision，不接受密码。可调角色、状态和租户 |
| PUT /{id}/password | password、revision |
| DELETE /{id}?revision=版本号 | 逻辑删除 |

冲突或过期版本返回 409，重新加载后核对资料。写操作由服务端校验授权，使用事务和行锁，Redis 会话注销与数据库提交不属于同一个分布式事务。新增管理接口均标记 @Audited。

## 租户管理

当前租户详情与租户详情使用同一响应：id、name、userCount、enabledUserCount、adminCount、managedTenantCount、current、managed、canUpdate、canDelete。canUpdate/canDelete 由服务端按"当前租户或自己创建的租户 + 权限"判定，前端只据此显示按钮；范围外一律 404。

| 请求 | 参数及结果 |
| --- | --- |
| GET /api/system/tenants/page | keyword（最多 80 字符）、page、size（默认 10，最多 100）；返回 items、total |
| GET /api/system/tenants/current | 当前租户详情 |
| GET /api/system/tenants/{tenantId} | 范围内租户详情 |
| POST /api/system/tenants | tenantId、tenantName；创建后初始化菜单与角色，重复代码返回 409 |
| PUT /api/system/tenants/{tenantId} | tenantName（非空最大 80）；更新后的详情 |
| DELETE /api/system/tenants/{tenantId} | 空响应体；租户下仍有账号或通知、知识、会话数据时返回 409，删除会清空该租户的组织配置 |
| PUT /api/system/tenants/{tenantId}/status | tenant:status 按钮权限；停用后该租户所有账号无法登录 |
| PUT /api/system/tenants/{tenantId}/plan | tenant:plan 按钮权限；调整到期时间和账号上限 |

租户代码创建后不可修改。表结构未变，状态、套餐通过接口维护；到期时间以 Unix 毫秒存储。

## 组织、菜单与授权

[V4 迁移](origin-auth/src/main/resources/db/migration/V4__organization.sql) 保留原有角色编码，已有用户部门和岗位默认为空。每个租户初始化 27 个内置页面及 ADMIN、MEMBER，新租户开户事务也会初始化。组织配置仅限当前登录租户。升级前备份身份库，先由单体或认证服务执行迁移，再更新系统服务和前端。

1. 在 [部门管理](http://127.0.0.1:5173/#/departments) 建立上下级部门，可选本租户启用的负责人。禁止循环、直接停用或删除仍有下级及用户的部门。
2. 在 [岗位管理](http://127.0.0.1:5173/#/jobs) 维护名称、编码、说明、排序和状态。岗位在租户内共享，不限定某个部门。
3. 在 [菜单管理](http://127.0.0.1:5173/#/menus) 调整标题、分组、排序、启停。自定义菜单使用纯文本说明页。内置菜单绑定固定组件，不允许删除。核心入口保留。
4. 在 [角色管理](http://127.0.0.1:5173/#/roles) 按菜单授权查看，部门和岗位可另选维护，日志可另选导出。ADMIN 保留全部启用权限。撤权后下个请求重新校验。
5. 在用户管理新增或编辑，按租户选择一个角色、一个可选部门和一个可选岗位。切换租户时前端重置角色并清空组织关系，服务端校验目标租户。

用户目录授权可选 ALL（本租户全部）、DEPARTMENT（本部门，不含下级，无部门时仅本人）、SELF（仅本人）。该范围约束用户列表、分页、详情和看板用户统计。没有用户目录权限时看板只显示快捷入口。

| 接口 | 说明 |
| --- | --- |
| GET /api/system/access | 当前账号的角色、部门、岗位和有效菜单及操作权限 |
| GET /api/system/organization/{kind} | 当前租户数据及关联数。kind 取 roles、menus、departments、jobs |
| POST /api/system/organization/{kind} | 新增，编码不可变。菜单小写，其余大写 |
| PUT /api/system/organization/{kind}/{code} | 完整配置和 revision。角色需提交 menus、writes、dataScope |
| DELETE /api/system/organization/{kind}/{code}?revision=版本号 | 删除自定义配置。有关联或版本冲突返回 409 |

## 在线用户与个人中心

| 请求 | 权限与结果 |
| --- | --- |
| GET /api/system/online | online 菜单查看权限；当前租户在线用户列表，含会话数和是否当前会话 |
| DELETE /api/system/online/{id} | online 菜单维护权限；强制下线指定用户，注销其所有会话，不能强制下线自己 |
| GET /api/auth/me | 已登录账号；个人资料：id、username、nickname、tenant、role、department、job、lastLoginAt |
| PUT /api/auth/profile | 修改本人昵称，返回更新后的 Me |
| PUT /api/auth/password | 修改本人密码，成功后重新签发令牌并注销旧会话 |

## 通知公告与消息中心

[Flyway V7](origin-auth/src/main/resources/db/migration/V7__notices.sql) 保存通知/预警和按用户隔离的收件/已读状态。发布范围可为当前租户全员、角色、部门或指定启用用户；撤回后接收人不再可见。

| 请求 | 权限与结果 |
| --- | --- |
| GET /api/system/notices/admin/page | notices 菜单查看权限；当前租户通知分页（keyword、type 筛选） |
| GET /api/system/notices/audience | notices 菜单维护权限；可选角色、部门与用户 |
| POST /api/system/notices | 维护权限；发布通知或预警并生成收件记录 |
| PUT /api/system/notices/{id}/revoke | 维护权限；撤回当前租户通知 |
| GET /api/system/notices/unread-count | 已登录用户；当前用户未读数 |
| GET /api/system/notices/inbox | 收件箱分页，支持 type 与 unreadOnly 筛选 |
| PUT /api/system/notices/{id}/read | 该通知的接收人；标记已读 |
| PUT /api/system/notices/read-all | 当前用户全部已读 |

消息中心页面对收件箱做完整展示（筛选、分页、单条/全部已读、未读数轮询）；铃铛弹窗仍可用。邮件、短信通道第一版不接。

## 日志审计

管理员登录后打开 [登录日志](http://127.0.0.1:5173/#/logins) 或 [操作日志](http://127.0.0.1:5173/#/operations)。首次升级由单体或认证服务执行 [Flyway V2](origin-auth/src/main/resources/db/migration/V2__audit_events.sql)。仅记录启用后的事件。

| 请求 | 说明 |
| --- | --- |
| GET /api/system/audit/{category} | items、total、failures 和字符串 snapshot，按事件完成时间和 ID 倒序 |
| GET /api/system/audit/{category}/export | 相同条件导出 UTF-8 CSV，超过 5000 条返回 400 |

- username、ip、action、requestId 为子串过滤。result 取 success 或 failure，HTTP 状态从 400 起计为失败。
- from 含起点，until 不含终点，均为 Unix 毫秒。page 从 1 开始，size 默认 10，最大 100。翻页和导出带回 snapshot。
- 在 Spring MVC 控制器方法上标记 `@Audited("操作名称")` 即可采集，业务自身仍需鉴权与租户校验。仅写入白名单字段，不记录请求体、响应内容或凭据。写入失败时保留原业务结果，可能漏记；没有自动清理与归档，部署前需确定保留周期。

## 服务监控与缓存监控

| 请求 | 权限与结果 |
| --- | --- |
| GET /api/system/monitor/services | 服务监控菜单权限；当前服务实例、JVM 指标和 MySQL/Redis 健康探测 |
| GET /api/system/monitor/cache | 缓存监控菜单权限；Redis 全局汇总指标 |

缓存监控针对共享 Redis 数据库，只返回汇总指标，不返回键名、键值或会话令牌。命中率按 Redis 自启动以来的累计命中数 /（命中数 + 未命中数）计算，不代表单租户数据。

## AI 客服

- AI 对话通过 OpenAI Responses API 发起流式请求：`POST /api/ai/chat` 返回 `text/event-stream`，事件依次为 meta（conversationId、sources）、delta（文本增量）、done；生成或上游失败为 error 事件，前端保留已收到的部分输出并单独显示失败原因。`OPENAI_BASE_URL` 未设置时默认 `https://api.openai.com`，只提供主机时补 `/v1` 再拼接 `/responses`；其他服务必须显式设置该变量。
- **独立 Embedding 配置**：聊天和向量索引可共用同一 OpenAI 兼容服务，也可分开。当聊天服务不支持 embedding 时，必须同时设置 `OPENAI_EMBEDDING_BASE_URL`、`OPENAI_EMBEDDING_API_KEY` 和 `OPENAI_EMBEDDING_MODEL`，指向支持 `/embeddings` 的服务；只设置独立地址或密钥会在启动时明确报错，避免将聊天密钥发送给其他主机。[AiVectorStoreConfiguration](origin-ai/src/main/java/com/open/origin/AiVectorStoreConfiguration.java) 创建专用 `EmbeddingModel`，共享与独立配置均只拼接一次 `/embeddings`。
- **索引一致性**：新增和重新索引失败返回 500，条目保留，可稍后重试。更新先按版本写入数据库，再调用向量服务，失败时只补偿本次版本；检索会核对数据库中的正文、标题、启用/删除状态及向量版本，过期向量不会进入回答。重新索引先按租户和条目删除旧向量，同版本使用固定文档 ID。数据库与向量补偿均失败时需人工重新索引。
- AI 知识库可导入 UTF-8 TXT/Markdown 文件（单条内容不超过 10000 字符）。提问、AI 回复和人工聊天消息写入 `ai_conversation`、`ai_conversation_message`；向量相关度低于 `AI_HANDOFF_SIMILARITY_THRESHOLD`（默认 0.3）时由大模型回答（明确标注无知识库依据），也可手动转人工。客服从"人工客服"页面领取会话，通过 `/ws/ai/support` 实时收发；WebSocket 使用一次性 60 秒连接票据，网关模式可通过 `AI_WS_URI` 配置。
- 纯问候、感谢等固定闲聊（如"你好""谢谢""hello"）跳过向量检索，直接调用聊天模型；带业务内容的问题仍先检索知识库。识别采用完整短语匹配，避免"你好，帮我查退款"被误判为闲聊。对话请求中 conversationId 必须是 1–64 位字母、数字、下划线或短横线，且以本租户代码加短横线开头。

## 可选组件与验证边界

- 通过 `docker compose --profile mq up -d rabbitmq` 启动 RabbitMQ，管理界面端口 15674，AMQP 端口 15673。当前仅提供容器配置，尚无业务消息生产者或消费者。
- Maven 的 nacos profile 为三个独立服务入口加入服务发现及负载均衡依赖。另需可访问的 Nacos、连接地址、凭据和网络配置。未验证注册中心联调。
- Maven 测试使用 H2、模拟登录身份和并发插入冲突；真实 MySQL、Redis 和网关通过 smoke.ps1 验证，该脚本会新增本地审计记录。测试不调用真实模型服务。
- 前台运行的应用使用 Ctrl+C 停止。使用 `docker compose --profile mq stop` 停止中间件并保留数据。重新打包前先停止正在运行的 JAR。
