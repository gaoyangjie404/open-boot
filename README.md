# Origin · 起源

个人 Java 脚手架和企业后台的首个可运行版本。根包 `com.open.origin`。详见[架构设计](docs/架构设计.md)。

| 入口 | 地址或端口 | 职责 |
| --- | --- | --- |
| open-vue | http://127.0.0.1:5173 | Vue 3 登录、用户管理和日志审计 |
| origin-server | 18080 | 单体入口 |
| origin-auth | 18081 | 登录、退出、数据库迁移，独立服务入口 |
| origin-system | 18082 | 用户管理、租户绑定、审计检索和 CSV 导出，独立服务入口 |
| origin-ai | 18083 | AI 客服、知识库、RAG，独立服务入口 |
| origin-gateway | 18090 | 微服务 API 入口 |
| Docker Compose | MySQL 23386 / Redis 16379 | 仅绑定回环地址 |

## Windows 本地启动

需要 JDK 21、Docker Compose、Node.js 22.12+ 和 npm。在后端目录 `open` 的 PowerShell 执行。下面的 JDK 路径按本机填写，切换仅影响当前终端。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.11'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
. .\init-local.ps1
docker compose up -d
.\mvnw.cmd clean verify
java -jar origin-server/target/origin-server-1.0.0-SNAPSHOT.jar
```

首次启动等待 MySQL 初始化完成。Flyway 自动建表。init-local.ps1 首次生成根目录 .env，之后读取该文件。只在本地查看 ORIGIN_ADMIN_PASSWORD，租户代码为 default，用户名为 admin。不要提交、分享或随意重新生成 .env。已有账号不会因更改环境变量自动重置密码。初始建号后可以从运行环境移除管理员密码。

另开终端，从后端目录 `open` 切换到同级前端目录。

```powershell
cd ../open-vue
npm.cmd ci
npm.cmd run build
npm.cmd run dev -- --host 127.0.0.1
```

打开 http://127.0.0.1:5173 。令牌只在页面内存中保存，刷新后重新登录。前端构建产物位于 open-vue/dist，独立部署时需反代 /api 到对应后端。

## 微服务模式

沿用上面的构建结果和数据库。分别在四个终端中设置相同的 JAVA_HOME、Path 并执行 `. .\init-local.ps1`，再各执行一条启动命令，优先启动认证服务。AI 服务没有配置模型密钥时仍可启动，但实际聊天和向量索引需要 `OPENAI_API_KEY` 及支持向量搜索的 Redis Stack。

```powershell
java -jar origin-auth/target/origin-auth-1.0.0-SNAPSHOT-exec.jar
java -jar origin-system/target/origin-system-1.0.0-SNAPSHOT-exec.jar
java -jar origin-ai/target/origin-ai-1.0.0-SNAPSHOT-exec.jar
java -jar origin-gateway/target/origin-gateway-1.0.0-SNAPSHOT.jar
```

前端启动前设置 `$env:ORIGIN_API='http://127.0.0.1:18090'`。默认网关使用本机固定地址。两个模式同时运行时，在后端目录 `open` 执行 `.\smoke.ps1` 验证跨模式登录、访问、退出及旧令牌失效。脚本适用于本地初始管理员未改密的环境。

## 系统管理 · 用户管理

打开 [用户管理](http://127.0.0.1:5173/#/users)。[Flyway V3](origin-auth/src/main/resources/db/migration/V3__user_management.sql) 先将已有租户代码写入 sys_tenant，再扩展 sys_user。升级时先备份身份库，优先启动认证服务或单体完成迁移，然后升级系统服务和前端。MySQL 的 DDL 不保证整体回滚，回退前应核对迁移后的新增数据。

- 普通 ADMIN 只可维护当前租户。初始 default/admin 带 tenant_manager 标记，可在新增用户时勾选"同时创建租户并开通首位管理员"。新租户与首位 ADMIN 同事务创建，managed_by 只授权创建者管理该租户的用户。升级前其他租户不会自动授权给初始管理员。创建新 ADMIN 不会赋予开户权限。
- 每个账号绑定一个租户，租户内用户名唯一。在编辑中改变绑定租户属于转移，用户 ID 和密码保留，原租户下无法再登录。确认目标角色后保存。原审计记录不迁移。看板和审计仍以登录租户为准。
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

## 租户列表

打开 [租户列表](http://127.0.0.1:5173/#/tenants) 可按租户代码或名称搜索并分页查看成员数、启用人数。服务端根据会话身份限制结果：普通账号只看到当前租户，拥有租户管理标记的初始管理员还可看到自己创建的租户。点击"查看用户"会进入用户管理并选中该租户，后端仍会重新校验租户范围。

| 请求 | 参数及结果 |
| --- | --- |
| GET /api/system/tenants/page | keyword（可选，最多 80 字符）、page（默认 1）、size（默认 10，最多 100）；返回 items、total。每项含 id、name、userCount、enabledUserCount、current、managed |

此列表为只读查询。当前 sys_tenant 尚无停用状态、有效期或套餐字段；租户停用、删除、套餐和有效期管理尚未接入。

## 服务监控与缓存监控

在"系统监控"中打开服务监控可查看当前进程名称、运行时长、JVM 堆内存、线程数，以及 MySQL 和 Redis 的连通状态与探测耗时。缓存监控读取当前 Redis 实例的版本、数据库键总数、内存、客户端、命令吞吐和累计命中率。两个页面都提供手动刷新。

| 请求 | 权限与结果 |
| --- | --- |
| GET /api/system/monitor/services | 需要服务监控菜单权限；返回当前服务实例、JVM 指标和 MySQL/Redis 健康探测 |
| GET /api/system/monitor/cache | 需要缓存监控菜单权限；返回 Redis 全局汇总指标 |

缓存监控针对共享 Redis 数据库，只返回汇总指标，不返回缓存键名、键值或会话令牌。命中率按 Redis 自启动以来的累计命中数 /（命中数 + 未命中数）计算，不代表单租户数据。当前不提供缓存清理、键查询或告警操作。

## 角色、菜单、部门和岗位

[V4 迁移](origin-auth/src/main/resources/db/migration/V4__organization.sql) 保留原有角色编码，已有用户部门和岗位默认为空。每个租户初始化 27 个内置页面及 ADMIN、MEMBER，新租户开户事务也会初始化。组织配置仅限当前登录租户。升级前备份身份库，先由单体或认证服务执行迁移，再更新系统服务和前端。

1. 在 [部门管理](http://127.0.0.1:5173/#/departments) 建立上下级部门，可选本租户启用的负责人。禁止循环、直接停用或删除仍有下级及用户的部门。负责人停用、转移、删除前须先解除负责关系。
2. 在 [岗位管理](http://127.0.0.1:5173/#/jobs) 维护名称、编码、说明、排序和状态。岗位在租户内共享，不限定某个部门。
3. 在 [菜单管理](http://127.0.0.1:5173/#/menus) 调整标题、分组、排序、启停。自定义菜单使用纯文本说明页。内置菜单绑定固定组件，不允许删除。核心入口保留。新增业务页面需要在前端注册视图，同时在后端校验权限。
4. 在 [角色管理](http://127.0.0.1:5173/#/roles) 按菜单授权查看，部门和岗位可另选维护，日志可另选导出。ADMIN 保留全部启用权限。角色、菜单和账号写入只允许 ADMIN。所有账号保留当前会话入口。撤权后下个请求重新校验，非管理员导航在切换页面、窗口重新聚焦或请求被拒时更新。
5. 在用户管理新增或编辑，按租户选择一个角色、一个可选部门和一个可选岗位，分别使用 role、department、job 编码。同租户未传部门或岗位时保留原值，空字符串表示解除绑定。切换租户时前端重置角色并清空组织关系，服务端校验目标租户。管理员也可从角色、部门和岗位列表点击人数进入对应用户筛选。

用户目录授权可选 ALL（本租户全部）、DEPARTMENT（本部门，不含下级，无部门时仅本人）、SELF（仅本人）。该范围约束用户列表、分页、详情和看板用户统计。没有用户目录权限时看板只显示快捷入口。日志授权按整个租户生效，部门和岗位不自动授予业务权限。

| 接口 | 说明 |
| --- | --- |
| GET /api/system/access | 当前账号的角色、部门、岗位和有效菜单及操作权限 |
| GET /api/system/organization/{kind} | 当前租户数据及关联数。kind 取 roles、menus、departments、jobs |
| POST /api/system/organization/{kind} | 新增，编码不可变。菜单小写，其余大写，可含数字、短横线和下划线 |
| PUT /api/system/organization/{kind}/{code} | 完整配置和 revision。角色需提交 menus、writes、dataScope，部门可传 parent 和 leaderId |
| DELETE /api/system/organization/{kind}/{code}?revision=版本号 | 删除自定义配置。有关联或版本冲突返回 409 |

## 日志审计

管理员登录后打开 [登录日志](http://127.0.0.1:5173/#/logins) 或 [操作日志](http://127.0.0.1:5173/#/operations)。首次升级由单体或认证服务执行 [Flyway V2](origin-auth/src/main/resources/db/migration/V2__audit_events.sql)。独立模式需先完成迁移再启用系统服务。仅记录启用后的事件。

| 请求 | 说明 |
| --- | --- |
| GET /api/system/audit/{category} | 返回 items、total、failures 和字符串 snapshot。每项包含详情，按事件完成时间和 ID 倒序 |
| GET /api/system/audit/{category}/export | 以相同条件导出 UTF-8 CSV，忽略页号和页大小，超过 5000 条返回 400。无删除或清空接口 |

category 取 logins 或 operations。请求头 origin-token 必填。未登录返回 401，没有对应日志查看或导出权限返回 403，租户从会话账号查库确定。查询参数均可选。

- username、ip、action、requestId 为子串过滤。result 取 success 或 failure，HTTP 状态从 400 起计为失败。
- from 含起点，until 不含终点，均为 Unix 毫秒。前端将北京时间结束日期转为次日零时，页面和 CSV 均按北京时间展示。
- page 从 1 开始，size 默认 10，最大 100。翻页和导出带回首次查询的 snapshot，限制事件 ID 上界。重新查询和刷新时去掉上界。导出使用已提交的查询条件。列表和导出本身也会写操作日志。

### 接入新业务

在 Spring MVC 控制器方法上标记 `@Audited("操作名称")`，业务自身仍需执行鉴权、租户校验与数据权限检查。参考 [UserController](origin-system/src/main/java/com/open/origin/UserController.java)。[AuditTrail](origin-common/src/main/java/com/open/origin/AuditTrail.java) 在请求前读会话身份，结束时同步写一条记录，响应头 X-Request-Id 用于关联事件。没有注解的接口、后台任务和网关直接拒绝的请求不在该采集范围。

- 登录失败时仅归属数据库可识别的租户，未匹配用户名显示为"未匹配账号"。失败记录中的账号是尝试登录的目标。无法归属租户的事件保留空 tenant_id，各租户均查不到。退出登录属于操作日志。
- 连接 IP 来自服务端直接连接，对代理部署可能仅代表网关。浏览器和系统为 User-Agent 推断。仅写入白名单字段，不记录请求体、查询串、响应内容、凭据或原始客户端头。
- 写入失败时记录请求 ID 和状态并保留原业务结果，可能漏记。当前没有自动清理、归档、防篡改副本或持久重试。部署前需确定保留周期，配置数据库权限、容量告警并核对备份策略。

## 可选组件与验证边界

- AI 对话通过 OpenAI Responses API 发起流式请求，后端将文本增量作为 `text/event-stream` 转发给浏览器。`OPENAI_BASE_URL` 默认 `https://api.openai.com`；只提供主机时补 `/v1`，显式 `/v1` 或自定义 API 前缀保持不变，再拼接 `/responses`。服务端需支持 `stream: true`。知识检索使用 Redis Stack 向量索引，向量由 embedding 模型生成。
- **独立 Embedding 配置**：聊天和向量索引可共用同一 OpenAI 兼容服务，也可分开。当聊天服务不支持 embedding（如仅支持 CLI 工具的代理），必须同时设置 `OPENAI_EMBEDDING_BASE_URL`、`OPENAI_EMBEDDING_API_KEY` 和对应的 `OPENAI_EMBEDDING_MODEL`，指向支持 `/embeddings` 的服务。未设置独立配置时，才会使用聊天服务作为 embedding 服务；只设置独立地址或密钥会在启动时明确报错，避免将聊天密钥发送给其他主机。[AiVectorStoreConfiguration](origin-ai/src/main/java/com/open/origin/AiVectorStoreConfiguration.java) 创建专用 `EmbeddingModel`。
- **Embedding 路径**：共享与独立 embedding 配置使用同一地址规则，API 前缀后只拼接一次 `/embeddings`，兼容主机地址、`/v1` 地址及完整 embedding 端点。独立地址和密钥必须成对提供。
- **索引一致性**：新增和重新索引失败返回 500，条目保留，可稍后重试。更新先按版本写入数据库，再调用向量服务；失败时只补偿本次版本，不覆盖并发的新修改，并尽力恢复原内容的向量。数据库或向量补偿仍可能失败，因此客户端需刷新确认状态并手动重新索引。检索会核对数据库中的正文、标题、启用/删除状态及向量版本，过期向量不会进入回答。重新索引先按租户和条目删除旧向量，同版本使用固定文档 ID，避免重复累积。
- AI 知识库可导入 UTF-8 TXT/Markdown 文件（单条内容不超过 10000 字符）。提问、AI 回复和人工聊天消息写入 `ai_conversation`、`ai_conversation_message`；向量相关度低于 `AI_HANDOFF_SIMILARITY_THRESHOLD`（默认 0.3）时自动排队，也可手动转接。客服从"人工客服"页面领取会话，通过 `/ws/ai/support` 实时收发；WebSocket 使用一次性 60 秒连接票据。网关模式的 WebSocket 目标可通过 `AI_WS_URI` 配置。
- 纯问候、感谢等固定闲聊（如“你好”“谢谢”“hello”）跳过向量检索，直接调用聊天模型；带业务内容的问题仍先检索知识库。识别采用完整短语匹配，避免“你好，帮我查退款”一类问题被误判为闲聊。
- 通过 `docker compose --profile mq up -d rabbitmq` 启动 RabbitMQ，管理界面端口 15674，AMQP 端口 15673。当前仅提供容器配置，尚无业务消息生产者或消费者。
- Maven 的 nacos profile 为 origin-auth、origin-system、origin-ai 三个独立服务入口加入服务发现及负载均衡依赖。另需可访问的 Nacos、连接地址、凭据和网络配置。使用发现路由时设置 AUTH_URI 为 lb://origin-auth-service，SYSTEM_URI 为 lb://origin-system-service，AI_URI 为 lb://origin-ai-service。未验证注册中心联调。
- Maven 测试使用 H2、模拟登录身份和并发插入冲突。真实 MySQL、Redis 和网关通过 smoke.ps1 验证，该脚本会新增本地审计记录。生产上线前需补充安全配置和权限管理，详见设计文档。
- 前台运行的应用使用 Ctrl+C 停止。使用 `docker compose --profile mq stop` 停止中间件并保留数据。重新打包前先停止正在运行的 JAR。

### 审查修复回归

- 登录先在锁外校验密码，再由 `LoginSessionService` 在短事务中锁定账号、复查版本和凭据并签发令牌；与用户管理的改密、迁移及会话注销共享账号行锁。
- Maven 测试覆盖登录与账号修改并发、知识库补偿及并发版本保护、旧向量过滤、重新索引、400/406/415 JSON 错误，以及通过本地 HTTP 模拟 embedding 服务检查实际请求路径。测试不调用真实模型服务。
- `open-vue` 执行 `npm test` 验证部分回答后失败、网络中断、首段前失败与成功流式输出，再执行 `npm run build`。这些检查不替代浏览器视觉及真实服务回归。
