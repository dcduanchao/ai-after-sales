# M3：基于 Ollama 和 Qdrant 的政策 RAG

保持原有「咨询客服 → 查店铺政策」入口和请求契约。开启 RAG 后，不再走关键词摘录，也不会在服务故障时悄悄回退到旧版本。不开启时，原有 MySQL 摘录模式仍可离线演示；这不是 RAG。

## 在 IDEA 启动

1. 已有 M3 数据库不用执行新 SQL；没有 M3 表时，按 [M3 政策问答](m3-policy.md) 从唯一的 `mysql57.sql` 执行 M3 区块。在专用演示库启用种子，得到两家店、各两版政策。
2. 在 Ollama 已启动的机器上运行 `ollama pull qwen3-embedding:0.6b`。后端不自动拉模型。已有 Ollama 或 Qdrant 可直接复用；为本项目使用**独立集合**，不要填已有业务集合名。如果没有 Qdrant，可在 IDEA Terminal 执行 `docker compose -f compose.rag.yaml up -d qdrant`，只启动本地 Qdrant。Qdrant URL 用 REST 端口 **6333**，不是 gRPC 的 6334。
3. IDEA **AI After Sales (dev) → Edit Configurations**，使用私有运行配置添加下列变量，保留当前 OpenAI 兼容配置。已有远程服务时把地址换成自己的；密钥不要提交。

| 变量 | 默认或示例 |
|---|---|
| `POLICY_RAG_ENABLED` | `true` 打开完整链路；默认 `false` |
| `OLLAMA_BASE_URL` | `http://127.0.0.1:11434` |
| `OLLAMA_EMBEDDING_MODEL` | `qwen3-embedding:0.6b` |
| `POLICY_QDRANT_URL` | `http://127.0.0.1:6333` |
| `POLICY_QDRANT_COLLECTION` | `after_sales_policy_rag_v1` |
| `POLICY_QDRANT_API_KEY` | 连接需要认证的 Qdrant 时填写 |
| `POLICY_RAG_MIN_SCORE` | Cosine 阈值，初始 `0.55`；上线前按本店评测调节 |
| `POLICY_RAG_HTTP_TIMEOUT` | Ollama/Qdrant 单次 HTTP 时限，默认 `12s` |
| `POLICY_EMBEDDING_REVISION` | 默认 `1`；模型同名换权重时同时换 revision 和集合 |

模型端用现有 `OPENAI_API_KEY`、`OPENAI_BASE_URL`、`OPENAI_MODEL`；如果 `SPRING_AI_MODEL_CHAT=none`，RAG 不生成，自动转人工。

## 流程与代码入口

```mermaid
flowchart LR
    Ask["客户指定已购店铺"] --> MySQL["MySQL：最新已发布且已生效版本"]
    MySQL --> ETL["TokenTextSplitter 切块"]
    ETL --> Embedding["Ollama 批量 Embedding"]
    Embedding --> Index["Qdrant 同步 Upsert"]
    Ask --> Query["问题 Embedding"]
    Query --> Search["Qdrant：店铺＋版本＋指纹＋索引格式"]
    Index --> Search
    Search --> Ground["回查本轮 MySQL 条款；排除冲突"]
    Ground --> Model["Spring AI ChatModel 据证据生成"]
    Model --> Guard["校验 JSON、引用 ID、逐字原文和数字"]
    Guard --> Save["重新核对版本；保存回答和出处"]
    Ground -->|空或冲突| Handoff["该店人工"]
    Guard -->|无效或服务失败| Handoff
```

- `SupportPolicyController` → `PolicyRagService`。权限和版本由 MySQL 决定，不由模型猜。检索和模型调用期间不持有 MySQL 事务；保存前重新读取当前政策，变化则丢弃旧答案并转人工。
- `PolicyVectorIndex`：每条条款单独按 token 切块（约 220 tokens，24 overlap），批量向量化；第一次查询当前版本时按需建索引。稳定 chunk ID 和同步 upsert 允许安全重试；后续只要当前指纹的索引已齐就跳过文档向量化。Qdrant 只存向量及定位元数据，不作为原文权威来源。
- Qdrant 检索按店铺、版本、内容指纹和索引格式硬过滤，返回 ID 后再次核对是否属于本轮从 MySQL 读取的条款。索引里的历史点不会用于回答，也不会自动删除。单个集合只能用一致的向量维度；更换 embedding 模型或维度时新建集合。上传由发布流程直接维护原 MySQL 表；本版没有管理界面或人工重排。
- 模型不接聊天记忆或工具；最多给 8 个检索片段，最多接受 4 条引用。校验能挡住不存在的引用、错抄原文及没有依据的阿拉伯数字，但不等于验证所有语义。页面仍展示店铺、版本和原文，供用户核对。
- 问题会发送给配置的 Ollama；问题和命中的条款会发送给配置的聊天模型。不会传 JWT 或订单信息；不要在政策咨询中输入密码、完整地址或支付资料。生产跨机部署时使用 TLS、认证和网络访问控制。

协议参考：[Spring AI 文本切块](https://docs.spring.io/spring-ai/reference/api/etl-pipeline.html) · [Ollama Embed API](https://docs.ollama.com/api/embed) · [Qdrant Query API](https://api.qdrant.tech/api-reference/search/query-points)

## 演示与排查

- `a2` 查询 A、B 两店「无理由退货期限是多久」，检查出处分别为 A-v2、B-v2。用「签收后还能反悔多久」检验语义召回，并查看引用，不用一条问法判断整个模型效果。
- 停止 Qdrant 或聊天模型，政策问题应该进入所选店铺的人工作台，普通订单查询仍可用。无足够证据也转人工，不用另一家店或旧版凑答案。
- 低召回先检查 Ollama 能否对同一模型执行 `/api/embed`、Qdrant 集合维度和阈值，别先把阈值调到零。若热重启后立即沿用旧索引，确认更换模型时使用了新集合。首次冷索引受 Ollama 加载和批量 embedding 影响，可用演示账户先问一次。
