# M2：会话历史和人工接管

## IDEA 启动

- 新库：正常执行唯一的 `backend/src/main/resources/db/schema/mysql57.sql`。
- 已有库：只在对应库执行同一 SQL 文件最末尾 **M2 开始 / M2 结束** 之间的两条 `CREATE TABLE IF NOT EXISTS`，不用重跑原来的建表或种子。
- 运行项目，在客户账号打开「咨询客服」。提问后刷新、重新登录，展开「已保存的聊天记录」。历史按消息 ID 分页，每页最多 50 条。本次上线之前的模型会话不回填到新聊天记录。

## 人工流程

1. 客户可从自己下过单的店铺选择「转人工」，并输入**发给该店铺**的问题。已有 AI 回复时先等回复结束或按停止；后端也会拒绝重叠操作。
2. 选中店铺的客服从工作台接管，处理客户消息。人工只看到当前人工阶段的消息，不会看到此前涉及其他店铺的 AI 对话。
3. 等待或人工处理中，流式及同步 AI 入口均拒绝新问题；客户可继续给人工发消息。由人工结束或客户选择「返回 AI」后才恢复 AI。
4. 两个并发坐席的接管由数据库行锁串行处理。人工读写绑定店铺、当前人工段和受理人；旧页面不能写入新的人工段。

## API

| 方法 | 路径（均以 `/api/v1` 开头） | 用途 |
|---|---|---|
| GET | `/assistant/conversation?before=消息ID` | 客户自己的历史；`before` 可省略 |
| GET | `/assistant/conversation/stores` | 可选择的本人订单店铺 |
| POST | `/assistant/conversation/handoff` | `{ "storeId": 1, "message": "问题" }` |
| POST | `/assistant/conversation/messages` | `{ "handoffKey": "...", "message": "补充" }` |
| POST | `/assistant/conversation/resume` | `{ "handoffKey": "..." }` |
| GET | `/staff/conversations` | 本店待接管和本人受理中的会话 |
| GET | `/staff/conversations/{id}/{key}` | 当前人工段的消息；支持 `before` |
| POST | `/staff/conversations/{id}/{key}/claim` | 接管 |
| POST | `/staff/conversations/{id}/{key}/messages` | `{ "handoffKey": "...", "message": "回复" }` |
| POST | `/staff/conversations/{id}/{key}/resolve` | 结束人工会话，恢复 AI |

## 失败与安全

AI 回复使用独立数据库租约，不跨模型网络调用持有数据库事务。完成后先持久化最终回复，再发送 SSE `done`。客户端停止、异常或超时时不保存半截 AI 答案；租约会释放，异常退出时最多等待 3 分钟过期。业务聊天历史和 Spring AI JDBC 上下文分别存储；退款确认凭证不会存进聊天历史，刷新后要重新生成确认卡片。会话租约、归属、人工资格和工单安全检查都不依赖模型。

模型超时返回 `AI_TIMEOUT`；模型工具参数不是合法 JSON 对象时返回 `AI_TOOL_OUTPUT_INVALID`。错误不会回显原始工具参数。通过模拟 OpenAI 接口验证，不要求真实密钥。
