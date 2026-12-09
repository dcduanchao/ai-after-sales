# M0–M1 开工清单

## 工程结构

```text
ai-after-sales/
├── frontend/    # Maven JAR，同源静态页面
├── backend/     # Spring Boot 应用、建表 SQL 和测试
├── scripts/     # 本机 HTTP 演示
├── pom.xml      # Maven 聚合
├── mvnw / mvnw.cmd / .mvn/
├── compose.yaml
└── .github/workflows/ci.yml
```

后端按 `controller / service / dao / entity` 分层；跨层数据放 `dto`，JWT、MVC 配置、定时任务和错误响应分别放 `security / config / worker / common`。使用 MyBatis-Plus Mapper，事务仍在服务层，行锁显式保留，Java 使用显式类型。M2 再引入 Spring AI 与会话。

## 提交顺序

| 编号 | 任务 | 验收 |
|---|---|---|
| 01 | 初始化 Maven Wrapper、CI、MySQL Compose、带注释的初始化 SQL 和 IDEA 运行配置 | JDK 21 可构建；初始化从空库成功；默认无 AI 密钥 |
| 02 | 用户、角色、店铺范围、登录与本地种子数据 | 客户能读取本人订单；另一个客户或非本店客服不能看到该订单 |
| 03 | 售后资格、提交、查询 | 按订单明细锁住业务检查；相同键重放，不同键也不能生成第二张活跃工单 |
| 04 | 审批、拒绝、审计和 Outbox | 审批原子创建退款与事件；并发审批只有一次成功；拒绝原因可查 |
| 05 | 模拟退款 Worker、结果查询与故障测试 | 审批返回待退款；最终查到退款；崩溃重启与重复领取不多扣一笔 |
| 06 | 演示流程与 CI 验收记录 | 附提交 SHA、测试数与跳过项，不把仅写好代码标成通过 |

## 开发环境和种子

- 基础 Compose 只要求 MySQL，不启动 Ollama、Qdrant、Redis 或真实支付。用环境变量管理数据库口令，示例值只适用于本地。数据库默认不对外网公开。依赖较长启动时用健康检查和启动重试，不以固定 sleep 代替就绪。
- 演示数据仅在专用本地库显式开启 SQL 种子：店铺 A、B；客户 A1 与 A2 属店铺 A；客服 S1 只在店铺 A 具有审批权限，客服 S2 只在 B。订单 A-1001 属于 A1，金额 299900 分，签收为演示基准日前 3 天；A-1002 属于 A2。第 3 条超期订单用于验收。
- 规则单测与集成验收用固定 Clock；交互演示脚本在全新演示库按首次启动时间生成种子。不得把种子脚本用于线上库。服务端日志和 Git 均不写入口令、令牌或真实订单。
- 从根目录执行 `./mvnw -B verify`；Windows 用 `.\mvnw.cmd -B verify`。MySQL 容器测试需 Docker；真实模型与向量测试分独立 profile，正常 CI 不开启。

## 第一版完成定义

按客户、客服两个身份完整跑一遍：登录 → 查单 → 提交 → 审批 → 轮询结果。缺 Docker、测试被跳过或只启动成功，都不等于首版验收通过。具体断言见 [API 契约与测试矩阵](api-and-acceptance.md)。

## IDEA 开工

从根 POM 导入两个模块。按 [README](../README.md) 先在专用空测试库执行带表与字段注释的 SQL，再使用共享 Run 配置启动。应用不会自动建表，已有表的库不可直接重跑全量 SQL。新代码保留 MySQL 5.7.44 下限；8.4 仅作兼容回归。
