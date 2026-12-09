# ai-after-sales

电商售后客服系统。用一笔模拟退款贯穿订单、工单、审批、异步处理与人工接管，随后接入 Spring AI 的工具调用、会话和 RAG。

**当前阶段：设计。** 本文档包不是可运行应用，命令、接口和测试均为待实现契约。首版不接真实支付，不导入客户数据，不改动 my-ai-agent。

## 开发入口

| 文档 | 内容 |
|---|---|
| [完整开发方案](docs/development-plan.md) | MVP、模块架构、状态机、表、接口、AI 接入与六个里程碑 |
| [M0–M1 开工清单](docs/m0-m1-backlog.md) | 空仓库到首笔退款的任务拆分、演示种子数据和验收命令 |
| [业务约束与数据设计](docs/domain-and-storage.md) | 退款资格、DDL 约束、事务与并发、不确定结果对账 |
| [API 契约与测试矩阵](docs/api-and-acceptance.md) | 示例请求、HTTP 语义、SSE、离线与联调验收 |

## 技术选型

JDK 21、Spring Boot 4.2.0、Spring AI 2.1.0。模块化单体；Spring MVC、Spring Security、MySQL 8.4、Flyway、Spring JDBC、JUnit、Testcontainers。Spring AI 从 M2 引入，Qdrant 与 Ollama 从 M3 引入。UI 只做同源的客户页与客服工作台，优先普通 HTML/JS，后续需要时再换 Vue。
