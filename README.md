# ai-after-sales

电商售后客服系统。M0–M1 实现客户查单、售后申请、人工审批和异步模拟退款，不调用真实支付；不启用 AI 时不需要模型密钥。另有智能客服，可查本人订单、售后进度与演示物流，并在客户确认后提交退款申请。政策问答提供可核对的原文引用。

- `frontend`：原生 HTML/CSS/JS，通过 Maven 模块提供同源静态资源。
- `backend`：JDK 21、Spring Boot 4.2.0、MyBatis-Plus 3.5.18、MySQL 5.7.44。MySQL JDBC 驱动保留；不使用 Flyway。
- `mcp-shipping-server`：独立的物流 MCP，只有只读模拟工具，不依赖模型或数据库。
- [MySQL 5.7 建表 SQL](backend/src/main/resources/db/schema/mysql57.sql)：唯一建表 SQL，业务表统一使用自增 `id`；关联字段不建外键约束。表和字段均有中文注释，业务唯一索引继续用于防重。应用默认不自动建表或升级表结构。脚本默认只建表；演示数据需在 SQL 会话中明确启用。

## 用 IntelliJ IDEA 开发和运行

### 1. 导入 Maven 模块

在 IDEA 选 **File → Open**，打开仓库根目录的 `pom.xml`，选择作为项目打开。等待 Maven 同步，确认左侧能看到 `frontend`、`backend` 与 `mcp-shipping-server`。在 **Project Structure → Project** 选 JDK 21，在 **Settings → Build Tools → Maven → Runner** 将 JRE 设置为 Project SDK。

### 2. 在 IDEA 初始化 MySQL 5.7

打开 **View → Tool Windows → Database**，新增 **MySQL** 数据源，填写你的本机或测试数据库连接。使用数据库管理账号新建空库：

```sql
CREATE DATABASE after_sales CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

选中 `after_sales`。如果要跑本地演示，在 IDEA 的**同一个 SQL Console 会话**先执行 `SET @after_sales_seed_demo = 1;`，再运行 [mysql57.sql](backend/src/main/resources/db/schema/mysql57.sql) 全部内容。也可以把设置语句和脚本一起粘到同一个 SQL Console 执行。不开启时只建表。运行后刷新表，在列详情中可以看到中文注释。建完表后，应用平时只需要该库的读写权限。**已有表的库不要重跑全量脚本。已有 M2 数据库升级时，只执行同一文件末尾「M3 开始 / M3 结束」区块；M4 不改表。若还没升级到 M2，先执行同文件的 M2 区块。** 旧版若已经留下迁移历史表，新应用不会读取、修改或删除它；本次没有对你的库执行任何 SQL。IDEA 没有 Database 窗口时，可在 IDEA 的 Terminal 使用 MySQL 客户端执行同一文件。

### 3. 运行后端和前端

在顶部运行配置选 **AI After Sales (dev)** → **Edit Configurations**，本机填写环境变量：

| 变量 | 值 |
|---|---|
| `DB_URL` | 填写你的 MySQL 5.7 JDBC URL；也可沿用 `application.yml` 的已有数据库地址 |
| `MYSQL_USER` | 此专用库的账号 |
| `MYSQL_PASSWORD` | 该账号的密码 |
| `JWT_SECRET` | 按当前配置提供至少 32 字节的随机密钥（标准 Base64）；多实例使用同一密钥，勿提交到仓库 |

登录逻辑不依赖 Spring Profile；模型默认由 `openai` profile 配置。不要把填过密码的共享配置提交；建议先复制为私有配置（关闭 **Store as project file**）再填写。默认只监听本机。点击 **Run** 后访问 `http://127.0.0.1:8080/`；前端随后端一起启动，不需要 npm 或另启前端服务器。

### 4. 演示和测试

用演示密码 `123456` 登录 `a1`，从订单 **1001** 提交售后；再用店铺 A 客服 `s1` 审批。刷新工单，状态从待退款变成已退款。`a2` 只能查自己的 **A-1002** 和 **B-1004**；`s2` 不能审批店铺 A。`1003` 用于演示超期。SQL 初始化 2 家店铺、4 个演示账号及其角色、4 张订单及明细，不预置工单或退款。新导入的 `a1`、`a2`、`s1`、`s2` 密码均为 `123456`，无需额外配置。登录不依赖 Spring Profile：只要演示账号已导入且启用，就能用默认密码登录。**正式库不要导入演示数据；如果已经导入，部署前须禁用这些账号或修改密码。** 不要将演示环境暴露到公网。若之前只建过表，需要演示时请用新的专用空库执行上述带种子的初始化，别在已有业务库重跑全量脚本。

### 如果已经导入旧版演示账号

不要重跑建表 SQL。如果这四个账号仍是旧版的禁用占位数据，只在**你的本地演示库**执行下方更新。它不会覆盖已经启用或已经有实际密码的账号，也不会改其他账号。

```sql
UPDATE app_user
SET password_hash = '$2a$10$9RSQxq5JkxeGWvOXIxs46u8qdtn3mceEE0K8tydFjD8AdCx83dCba',
    enabled = 1
WHERE enabled = 0 AND password_hash = '!DEMO_PASSWORD_PENDING!'
  AND (id, username) IN ((11, 'a1'), (12, 'a2'), (21, 's1'), (22, 's2'));
```

### 登录接口：JWT + 拦截器

- `POST /api/v1/auth/login`：提交 JSON `{"username":"a1","password":"123456"}`，返回 `accessToken`、`tokenType`、`expiresIn`（秒）、`username`、`roles`。后续请求附带 `Authorization: Bearer <accessToken>`。可用 `GET /api/v1/auth/me` 验证。
- `AuthController → AuthService / JwtTokens` 负责校验 BCrypt 和签发 JWT；`JwtInterceptor` 验签、检查有效期，并重新查询账号状态和角色。订单归属、店铺范围依然由业务层校验。
- JWT 有效期 30 分钟；不创建登录 Session，不用登录 Cookie，也不需要 CSRF 令牌。网页只把令牌保留在页面内存，退出、刷新页面或过期后要重新登录。退出只清除本地令牌，不会撤销已经签发的副本；目前无刷新令牌。
- 对外部署时使用 HTTPS，并在网关对登录请求限流。可在 IDEA Terminal 用 PowerShell 生成密钥：`$key = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($key); [Convert]::ToBase64String($key)`。把生成值填入私有运行配置或部署环境，不要发到日志或聊天。

### 智能售后客服（Spring AI 2.1.0）

继续使用 `application-openai.properties` 和仓库忽略的 `application-local1.properties`。在 IDEA 的私有运行配置里提供 `OPENAI_API_KEY`（也可以填本地 properties），按需覆盖 `OPENAI_BASE_URL`、`OPENAI_MODEL`。服务商地址使用其 API 根路径（例如以 `/v1` 结尾），不要把 `/chat/completions` 拼进去。模型须支持 OpenAI Chat Completions 工具调用。若只运行原有工作台，在 IDEA 环境变量里设 `SPRING_AI_MODEL_CHAT=none`；无需模型密钥。

用 `a1 / 123456` 登录，点页面右下角 **咨询客服** 打开聊天窗口。回答逐段出现，支持标题、粗体、列表、表格和代码块。可停止正在生成的回复，也可把当前对话下载成 Markdown。可以问：

- `帮我查订单 A-1001`
- `列出我的最近订单`（最多 10 笔）
- `订单 1001 能退款吗？`
- `我想申请订单 A-1001 的商品退款，因为不再需要了`
- `我的售后工单现在是什么状态？`

网页通过 `POST /api/v1/assistant/chat/stream` 接收 SSE；原有同步入口 `POST /api/v1/assistant/chat` 仍可使用。JSON 为 `{"message":"订单 A-1001 能退款吗？"}`，随请求附带登录后的 Bearer JWT。客服角色不能调用客户助手。刷新后重新登录同一账号，在客服窗口展开「已保存的聊天记录」即可查看历史。点击「转人工」选择自己下过单的店铺；等待或人工服务期间 AI 不回答。流式模型使用已有 JDBC 上下文（默认有效期 60 天）；同步入口不读取上下文，但同样保存用户消息和最终回答。详见 [M2 会话与人工接管](docs/m2-chat.md)。客服查单不依赖 Qdrant/Ollama。已有业务表无需重建，默认的 JDBC 会话初始化会建框架内部会话表，首次运行需有相应建表权限。提问内容和本次命中的必要订单/工单数据会发送给配置的模型服务商，请勿输入密码、验证码或支付资料。查单工具只读。流式聊天可通过 `check_refund_eligibility` 核实一条明细，然后用 `create_refund_request` 准备确认卡片。卡片列出商品明细、金额、可选原因和备注建议。模型不能提交申请；已登录的客户核对卡片并点击确认后，前端才调用 `POST /api/v1/assistant/refunds/confirm`。确认凭证只发给网页，5 分钟内有效，不能当登录令牌使用；后端会再次校验明细归属、资格和金额，并用同一凭证对应的幂等键提交。得到待审批工单不等于退款成功，仍走原有人工审批和模拟退款流程。

### M3 政策与 M4 物流、退款恢复

- [完整政策 RAG](docs/m3-policy-rag.md)：配置 Ollama、Qdrant 和聊天模型后开启 `POLICY_RAG_ENABLED=true`。只检索所选店铺的当前政策，显示引用；证据不足或冲突转人工。不开启时可用 [MySQL 摘录演示](docs/m3-policy.md)。
- [独立物流 MCP](docs/m4-shipping-mcp.md)：在 IDEA 先跑 **Shipping MCP Server**；给后端的运行配置加 `SHIPPING_MCP_URL=http://127.0.0.1:9091/mcp`，然后问客服「帮我查 A-1001 的物流」，或者调用 `GET /api/v1/orders/1001/shipment`。服务不启动不影响普通订单、售后和人工客服。
- [异步退款 Worker](docs/m4-refund-worker.md)：租约接管、超时后先按退款号对账、退避与幂等；仍为模拟退款。

### 在 IDEA 运行测试

- **规则单测：** 在 IDEA 打开 `RefundRulesTest` 并点击绿色运行箭头。
- **真实 MySQL 集成测试：** 用 IDEA 新建专用空库 `after_sales_it`，不能使用日常演示库或业务库。在 `AfterSalesIT` 的临时运行配置设置 `M1_TEST_JDBC_URL`、`M1_TEST_DB_USER`、`M1_TEST_DB_PASSWORD` 后运行；测试自行在该空库建表并清理测试记录。每次需新空测试库，或在确认无用且确认是自己的测试库后重置。未设置外部连接时，集成测试默认尝试 Testcontainers，需 Docker。
- **打包和全量回归：** 在 IDEA 的 Maven 窗口选根项目 **Lifecycle → package**。有 Docker 时直接选根项目 **verify** 可运行全部测试。

## 后端包结构

在 IDEA 打开 `backend/src/main/java/com/dc`：

```text
controller  HTTP 接口、参数校验：AuthController、OrderController、AfterSaleController
service     登录、订单、售后、退款事务与模型编排；service/tool 是只读客服工具
mapper      生成的 MyBatis-Plus Mapper 和补充的业务 SQL
entity      生成的表实体：AppUser、SalesOrder、SalesOrderItem、AfterSaleCase 等
dto         跨层使用的业务数据：OrderView、AfterSaleCaseView、CurrentUser 等
security    JWT 签发、验签、请求拦截和角色注解
config      Spring MVC 拦截器注册
worker      Outbox 模拟退款定时任务
common      统一异常和错误响应
```

跟代码时先看 `Controller → Service → Mapper`。例如查订单从 `OrderController` 进入，由 `OrderService` 校验归属，经 `SalesOrderMapper` 和 `SalesOrderItemMapper` 查询，再返回带多条商品明细的 `OrderView`。表实体不直接作为 HTTP 响应。

## 数据访问和 SQL

通用单表写入、查找用 MyBatis-Plus `BaseMapper`；范围查询、`FOR UPDATE`、审批条件更新、Outbox 与模拟网关台账使用参数化 Mapper SQL。事务仍在业务服务层。新 SQL 保持 MySQL 5.7 兼容，不使用 8.x 专有锁语法或窗口函数。日常开发默认 5.7.44，8.4 仅作兼容回归；已有 8.4 数据卷不可直接降级给 5.7 使用。

[完整开发方案](docs/development-plan.md) · [M0–M1 开工清单](docs/m0-m1-backlog.md) · [业务与存储](docs/domain-and-storage.md) · [API 与验收](docs/api-and-acceptance.md)
