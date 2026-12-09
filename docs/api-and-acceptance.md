# API 契约与测试矩阵

统一前缀 `/api/v1`。金额是最小货币单位。客户端不得提交买家 ID、退款金额或审批人身份。除了登录，所有 API 请求使用 `Authorization: Bearer <accessToken>`；身份由 MVC 拦截器验签后从数据库加载。未通过认证返回 401，角色不符返回 403，越过订单或店铺范围返回 404。

## 登录（已实现）

`POST /auth/login` 提交 JSON `{"username":"a1","password":"123456"}`。成功返回 `accessToken`、`tokenType: "Bearer"`、`expiresIn: 1800`、`username`、`roles`，错误密码返回 401。`GET /auth/me` 使用 Bearer 令牌获取当前账号及角色。没有登录 Session、CSRF 或服务端退出接口；网页退出仅丢弃令牌。

## 一笔模拟退款

| 顺序 | 操作 | 预期 |
|---|---|---|
| 1 | 客户登录后 `GET /orders/{id}` | 200，拿到自己的明细 ID |
| 2 | `POST /after-sales`，带 `Idempotency-Key: demo-refund-001` | 201，状态 SUBMITTED；同键同请求返回原结果 |
| 3 | 本店客服 `POST /staff/after-sales/{caseId}/decision` | 200，状态 REFUND_PENDING；审批不表示退款已经完成 |
| 4 | 客户 `GET /after-sales/{caseId}` | 最终 REFUNDED，存在退款业务号和金额 |

提交请求示例：

```json
{"orderItemId":10011,"reasonCode":"NOT_NEEDED","remark":"商品未使用，申请退款"}
```

审批请求示例：

```json
{"decision":"APPROVE","expectedVersion":0}
```

拒绝时 `decision=REJECT`，必须给出 `reason`。错误统一为 `{code,message,traceId}`。未登录 401；角色不允许 403；无权看到的订单、工单或会话 404；过期版本、已存在活跃工单或同键不同请求 409；语法正确但不符合退款规则 422，并给出稳定业务错误码。

## 智能售后客服（已实现）

**`POST /assistant/chat`**：要求 CUSTOMER Bearer JWT，请求 `{"message":"订单 A-1001 能退款吗？"}`（1–1000 字符），成功时返回 `{"answer":"…"}`。未登录 401，角色不匹配 403，输入无效 400，本实例并发满 429，模型未启用 503，上游失败或工具调用超限 502。

`AssistantController → AssistantService → ChatModel → 本人只读工具 → 业务 Service → DAO`。工具只接受订单号/ID、明细 ID 或工单 ID；当前登录身份由后端绑定，不进入工具参数。找不到和越权统一返回 `NOT_FOUND`。工单工具只回传编号、状态、明细、金额和币种，不回传备注或拒绝意见。单次最多 4 次模型调用、6 次工具调用；模型输出不触发写接口。不持久化会话历史。


**`POST /assistant/chat/stream`**：相同的 JWT 和请求体。客户端发起 POST 读取 `text/event-stream`，不是用 GET 的 `EventSource`。收到 `start` 时显示正在查询；`delta` 的 `text` 是真实模型增量；`reset` 表示工具调用前的草稿需要丢弃；`done` 表示完成；`error` 提供 `code` 和不含服务商细节的提示。浏览器可中止请求。认证和输入校验失败在流开始前返回普通 JSON HTTP 错误。聊天窗口用本地 Markdown-it 15.0.3（MIT）处理 Markdown，禁用原始 HTML 与图片，不需要 CDN。

测试用本地模拟 OpenAI HTTP 服务返回标准 `tool_calls`，配合真实 MySQL 校验本人数据、跨账号隔离、实际退款资格、待退款进度、调用轮数限制与上游错误响应，不需要真实 API Key。

## M2 会话契约（规划）

客户 `POST /conversations/{id}/messages` 返回 202 和 `messageId`；SSE `GET /conversations/{id}/events` 输出 `message.delta`、`message.completed`、`handoff.changed`、`error`。业务消息用持久化序号补齐，重连不重播历史 token。客服认领后用 `POST /staff/conversations/{id}/messages` 回复，仅限本店认领人。接管时停止展示流片段；模型完成回写前再次检查会话模式和当前运行标识，防止晚到的 AI 回复。

## 验收矩阵

| 用例 | 预期 | 测试层 |
|---|---|---|
| 签收 7 天精确边界、未签收、金额或币种不符 | 按规则处理，金额不采信请求 | JUnit + 固定 Clock |
| 客户试读他人订单或工单、异店客服审批、匿名写入 | 分别按接口契约拒绝且不泄漏信息 | MockMvc + MySQL |
| 两线程同键同请求 / 同键不同请求 | 一次落库 / 409；原结果可重读 | Testcontainers |
| 两线程不同键提交同明细 / 已退款后换键重提 | 只一张活跃工单 / 不得再退 | Testcontainers |
| 并发审批 / 审批与拒绝竞争 | 一个状态变更、一条审计、一笔退款 | Testcontainers |
| 模拟网关成功后本地崩溃 / 超时结果不明 | 重启后补齐；先对账，不产生第二笔退款 | Testcontainers + 可注入故障 |
| SSE 断线、模型超时、人工接管后 AI 晚到 | 补齐持久化消息；人工链路可用 | MockMvc + 可控模型 |
| 同名跨店政策、旧版政策、无检索证据 | 不越界、引用有效、缺证时转人工 | 隔离 Qdrant + 合成数据 |
| 物流 MCP 超时 | 报物流暂不可查，仍可查看工单与人工处理 | 独立协议测试 + 替身 |
| AI 已完成、人工接管 COLLAB、未知是否完成 | 区分三类，不把没观察到接管当完成 | 固定评测集 |

部署验收：基础版与 AI 联调版分开验证；默认只对外开放应用入口，数据库与向量库在内部网络；配置和密钥通过环境变量；启用健康检查和不含隐私的日志。发布前记录构建命令、SHA、测试数、跳过项及使用的 profile。
