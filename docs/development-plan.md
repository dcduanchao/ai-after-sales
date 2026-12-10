# ai-after-sales 完整开发方案

**项目目标：** 做一套能独立部署的电商售后客服系统。业务后端先完成订单、工单、审批和模拟退款，再让 Spring AI 接入这条链路。最终交付包括后端、轻量网页、可复现测试数据、自动化验收和部署说明。

## 1. MVP 范围

主场景：客户问「空调签收三天，能退吗？」→ AI 查询本人订单并引用适用政策 → 客户确认提交售后 → 客服审批 → 模拟退款 → 客户查看结果。政策缺失、订单信息不足或有争议时，转人工并附带会话摘要和已核实的信息。

- **客户：** 看本人的订单和工单、发消息、确认申请、主动转人工。
- **客服：** 接管本店会话、查看授权范围内的订单、审批或拒绝工单；拒绝要填写原因。
- **管理员：** 管理账号角色、店铺范围和政策版本，不默认兼任审批人。
- **首版约束：** 只做已签收订单、按订单明细整行退款、原路模拟退款；同一明细同一时间只允许一张活跃工单。退款资格以 Java 规则及业务数据为准，不采用模型对政策的解释作为判定。需要寄回、部分退款、多次退款和真实支付都延后。
- **前端：** Vue 3 或简单网页均可，首版只做客户聊天与售后详情页、客服工作台。账号数据用种子脚本；政策上传管理 API 属于后续扩展；M3 先用 MySQL 初始化可复现的版本和条款。不做商城、支付接入、全渠道客服或多 Agent。

## 2. 架构与代码目录

JDK 21、Spring Boot 4.2.0、Spring AI 2.1.0、Spring MVC。后端先用一个 Maven 应用，按 `controller / service / dao / entity` 分包。MySQL + 带注释的手动初始化 SQL 存业务数据，Spring MVC 拦截器校验 JWT 与角色；MySQL Outbox 和定时任务负责异步处理。M3 可用 MySQL 摘录离线演示，开启完整 RAG 时接入 Ollama Embedding、Qdrant 与 Spring AI ChatModel；三者不是基础功能的启动依赖。不先引入 Redis、MQ 或工作流引擎。

```mermaid
flowchart LR
    Web["客户页 / 客服工作台"] --> API["Spring MVC / JWT 拦截器"]
    API --> Business["订单 / 售后 / 会话"]
    API --> Agent["Spring AI Agent"]
    Agent --> Business
    Agent --> Knowledge["知识库检索"]
    Knowledge --> DB
    Knowledge --> Vectors["Ollama Embedding / Qdrant（RAG 模式）"]
    Agent --> Shipping["独立物流 MCP（可选）"]
    Business --> DB["MySQL"]
    DB --> Worker["Outbox Worker"]
    Worker --> Refund["模拟退款网关"]
```

| 业务边界 | 代码职责 |
|---|---|
| 登录与授权 | JWT 签发、请求验签、用户角色和店铺范围 |
| 订单 | 订单归属、明细、签收状态和已付金额 |
| 售后 | 资格校验、工单状态机、人工审批和异步退款 |
| 会话 | 消息、SSE、人工接管；保存用户可见的聊天记录 |
| 知识库 | 政策版本、摄取、索引、检索过滤和引用 |
| Agent | ChatClient、Advisor、Session Memory、意图识别、只读工具和回退 |

上表是业务边界，不是包名。请求走 `controller → service → dao`，业务规则和事务留在 `service`，表映射放 `entity`，跨层数据用 `dto`。JWT、配置、异步任务与统一异常分别放 `security / config / worker / common`。业务代码不依赖 Spring AI；先复用 `my-ai-agent` 里已学过的模式，不把教学仓库整体作为依赖。

## 3. 状态、并发与退款规则

**工单状态：** `SUBMITTED → REFUND_PENDING → REFUNDED`；审批拒绝进入 `REJECTED`。明确可重试的退款失败留在 `REFUND_PENDING` 并记录下次重试；结果不明时进入 `REFUND_REVIEW`，先按退款业务号查结果，再决定是否重试。不可恢复的失败也进入人工处理，不显示成已退款。首版不做撤销后重新审批。

**三个事务点：**
1. **提交申请：** 按当前账号查订单明细，锁该明细记录，在事务内检查签收、退款窗口、退款金额、活跃工单及是否已全额退过款，再创建工单与审计。退款金额以订单明细已付金额为准，币种随订单，不接受前端或模型报价。资格不通过不生成工单。
2. **审批：** 校验店铺和审批角色，按当前状态和 `version` 条件更新；同一事务写退款记录、审计、`RefundRequested` Outbox。重复审批不能再次创建退款。
3. **退款：** Worker 短事务领取事件并提交，不在锁内调网关；用固定退款业务号作为网关幂等键。成功后在事务内更新退款和工单，写结果事件。Worker 中断后可重新领取过期任务。幂等不依赖“只投递一次”。

**两个防重层次：** HTTP 重试复用 `Idempotency-Key`；同键同请求返回原结果，同键不同请求返回 `409`。业务层再按订单明细加锁、限制活跃工单，避免客户换一个键就绕过。模拟网关也要支持按业务号查询和幂等重放，覆盖“网关成功、本地提交前崩溃”的窗口。

## 4. 数据模型

| 表或表组 | 关键字段与约束 |
|---|---|
| `app_user / user_store_role` | 登录标识、密码哈希；`user_id / store_id / role` 唯一 |
| `sales_order / sales_order_item` | 店铺、买家、订单号；明细保存实付最小货币单位、币种、签收时间。客户列表索引覆盖店铺和买家 |
| `after_sale_case` | 明细 ID、买家、店铺、原因、状态、金额、币种、适用规则版本、`version`；为明细活跃工单查询和客服队列分别建索引 |
| `refund` | `case_id` 唯一、退款业务号唯一、执行状态、外部流水、最后错误码 |
| `idempotency_record` | 账号、操作、键的联合唯一；存请求摘要、结果引用，和业务变更在同一事务内提交 |
| `outbox_event / audit_log` | 事件 ID、聚合 ID、事件类型、状态、领取租约、重试次数、下次执行时间；审计含操作者、状态前后值及 `trace_id` |
| `support_conversation / support_message` | 店铺、客户、负责人、会话模式；消息有来源、序号；客户端消息 ID 在会话内唯一；工单可关联会话 |
| `support_policy_version / support_policy_clause` | 店铺、版本、生效日、发布状态和可引用条款；MySQL 决定本轮可用版本与出处 |

业务消息、工单和审计长期独立保存；Spring AI Session 是模型上下文，不作为用户可见记录或退款证据。金额用整数最小单位，数据库时间统一 UTC。退款窗口规则集中在 Java，使用可注入的 `Clock` 测试边界。

## 5. 接口契约

统一前缀 `/api/v1`。错误响应包含 `code`、`message`、`traceId`；未登录返回 `401`，角色不足返回 `403`，不可见的他人资源对外返回 `404`，状态冲突返回 `409`。

| 接口 | 用途 |
|---|---|
| `POST /auth/login` | JSON 登录并签发 30 分钟 JWT；角色和店铺范围由服务端获取 |
| `GET /orders/{id}` | 查询本人订单；客服走仅限本店的员工接口 |
| `POST /after-sales/eligibility` | 给定明细 ID，返回资格、原因、金额和适用规则；仅预检 |
| `POST /after-sales` | 客户显式确认后提交，带 `Idempotency-Key`，后端重新核验 |
| `GET /after-sales/{id}` | 查询工单和退款进度 |
| `GET /staff/after-sales` | 客服队列，按状态分页 |
| `POST /staff/after-sales/{id}/decision` | 审批或拒绝，包含 `expectedVersion`；审批成功只表示待退款 |
| `POST /conversations`、`POST /conversations/{id}/messages` | 创建会话；消息接收返回 `202` 与消息 ID，使用 `clientMessageId` 去重 |
| `GET /conversations/{id}/events`、`GET /conversations/{id}/messages` | SSE 更新与历史回查；页面重连先补已持久化消息，不承诺重播每个 token |
| `POST /conversations/{id}/handoff`、`POST /staff/conversations/{id}/claim` | 转人工、客服认领；认领用条件更新防止两人抢到同一会话。认领人可用员工消息接口回复 |
| `POST /assistant/policies/ask` | 指定本人下过单的店铺，问当前有效政策，有出处或转人工 |
| `GET /orders/{id}/shipment` | 校验本人订单后调用可选的独立物流 MCP；停服返回物流暂不可查 |

SSE 事件建议 `message.delta / message.completed / handoff.changed / error`。每个会话同一时刻只允许一条 AI 回复在生成。转人工时切换会话模式；已在运行的模型回复即使晚到，也要在持久化前校验模式，不能插到人工回复后面。

## 6. AI、RAG 与 MCP 接入顺序

1. **会话与可观测性：** 用 ChatClient + Session Advisor；自定义 Advisor 记录任务 trace、模型耗时和工具调用结果类别，不记录原始敏感参数。业务 Chat Stream 由 SSE 推送；输入补齐用结构化结果，解析失败可澄清或转人工。
2. **读工具：** 首批提供 `getOrderSummary`、`getShipmentStatus`、`checkRefundEligibility`。服务端绑定客户身份和店铺范围，工具参数只接受明细等业务标识。限制工具次数和超时；金额、审批结果及退款状态只读可信服务。
3. **政策检索：** MySQL 选定已授权店铺与当前政策；RAG 切块向量化、按范围召回、让模型据引文回答，再校验引用与版本。检索为空或冲突转人工；发布管理界面仍是扩展项。
4. **显式工作流：** Java 控制查单、查政策、确认、转人工和审批的步骤；LLM 只辅助理解、摘要和措辞。Skill 可保存客服处理流程，但不持有权限。先让本地物流接口可用，再单独增加 `mcp-shipping-server` 做远程只读工具实战；MCP 不可用时返回“物流暂不可查”，人工工单继续可用。[Spring AI 2.1.0 版本说明](https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/)

## 7. 开发里程碑与验收

| 里程碑 | 输出及验收门槛 |
|---|---|
| M0：工程骨架 | 创建新项目、MySQL Compose、手动初始化 SQL、测试配置、示例环境变量和种子账号；不启动模型即可 `mvnw verify` |
| M1：业务可用 | 订单查询 → 首次提交 → 人工审批 → Worker 模拟退款 → 查到结果。测订单越权、非法流转、重复键、换键并发提交和并发审批 |
| M2 起步：只读客服（已实现） | 调用 OpenAI Chat Completions 工具：查本人订单、退款资格和售后状态；先做单次问答，不写库 |
| M2：会话可用（已实现） | [持久化历史、店铺人工接管、AI 互斥及模型故障回归](m2-chat.md) |
| M3：政策问答（已实现） | [切块、Ollama / Qdrant、回答引用，空检索或冲突转人工](m3-policy-rag.md) |
| M4：异步与 MCP（已实现） | [退款崩溃恢复、超时对账与防重](m4-refund-worker.md)；[物流 MCP 独立启动和协议测试](m4-shipping-mcp.md) |
| M5：发布与评测 | Compose 一键启动演示，CI 默认无模型密钥；交付 API 样例、架构图、问题排查和一条演示脚本 |

**测试分层：** JUnit 规则单测；MockMvc 测授权和接口契约；Testcontainers + MySQL 测真实事务、唯一约束、并发和崩溃恢复；模型及向量联调用独立 profile 和测试集合，不连正在使用的 Qdrant。固定一组约 30 条合成客服案例，人工标记预期动作、引用及是否应转人工，至少包含跨店读取、无证据、恶意文档指令、模型超时及退款超时。安全与正确性用例必须全通过；首字延迟 P95、工具失败率、转人工率先测基线，不先承诺目标。AI 独立率按会话去重，仅计有明确完成证据且无人工接管的会话，出现 COLLAB 归非独立，未完成单列。

## 8. 第一个 PR

只交付 **M0 + M1 的最小切片**，不加 Spring AI 或 Qdrant 依赖：

1. 初始化 Maven、MySQL Compose、手动初始化 SQL 和两个种子用户角色，放入同店一张已签收订单、另一个客户的一张订单。
2. 实现 `GET /orders/{id}`、`POST /after-sales`、`POST /staff/after-sales/{id}/decision`、`GET /after-sales/{id}`。
3. 用 Outbox 和模拟网关跑通一笔真实持久化的模拟退款；README 给出启动与完整请求顺序。
4. PR 验收记录：JDK 21 构建结果、测试数、跳过项；重点验证跨客户查询被拒、重复提交只产生一张工单、重复审批只产生一笔退款，以及退款完成后换键重提也被拒。代码使用显式 Java 类型，不用 `var`。

- 具体 DDL 约束见[业务约束与数据设计](domain-and-storage.md)。
- HTTP、SSE 示例和可执行验收口径见 [API 契约与测试矩阵](api-and-acceptance.md)。
