# Origin · 起源

个人 Java 脚手架和企业后台的首个可运行版本。根包 `com.open.origin`。详见[架构设计](docs/架构设计.md)。

| 入口 | 地址或端口 | 职责 |
| --- | --- | --- |
| open-vue | http://127.0.0.1:5173 | Vue 3 登录和用户目录 |
| origin-server | 18080 | 单体入口 |
| origin-auth-service | 18081 | 登录、退出、数据库迁移 |
| origin-system-service | 18082 | 只读用户列表 |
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

沿用上面的构建结果和数据库。分别在三个终端中设置相同的 JAVA_HOME、Path 并执行 `. .\init-local.ps1`，再各执行一条启动命令，优先启动认证服务。

```powershell
java -jar origin-auth-service/target/origin-auth-service-1.0.0-SNAPSHOT.jar
java -jar origin-system-service/target/origin-system-service-1.0.0-SNAPSHOT.jar
java -jar origin-gateway/target/origin-gateway-1.0.0-SNAPSHOT.jar
```

前端启动前设置 `$env:ORIGIN_API='http://127.0.0.1:18090'`。默认网关使用本机固定地址。两个模式同时运行时，在后端目录 `open` 执行 `.\smoke.ps1` 验证跨模式登录、访问、退出及旧令牌失效。脚本适用于本地初始管理员未改密的环境。

## 可选组件与验证边界

- 通过 `docker compose --profile mq up -d rabbitmq` 启动 RabbitMQ，管理界面端口 15674，AMQP 端口 15673。当前仅提供容器配置，尚无业务消息生产者或消费者。
- Maven 的 nacos profile 为三个微服务入口加入服务发现及负载均衡依赖。另需可访问的 Nacos、连接地址、凭据和网络配置。使用发现路由时设置 AUTH_URI 为 lb://origin-auth-service，SYSTEM_URI 为 lb://origin-system-service。未验证注册中心联调。
- Maven 测试使用 H2、模拟登录身份和并发插入冲突。真实 MySQL、Redis 和网关通过 smoke.ps1 验证。现有演示仅含固定角色、租户隔离、登录、退出和只读列表。生产上线前需补充安全配置和权限管理，详见设计文档。
- 前台运行的应用使用 Ctrl+C 停止。使用 `docker compose --profile mq stop` 停止中间件并保留数据。重新打包前先停止正在运行的 JAR。
