# ai-after-sales

电商售后客服系统。M0–M1 实现客户查单、提交售后、客服审批／拒绝、异步模拟退款和进度查询。**不会调用真实支付系统，也不需要模型密钥。** 数据库开发基线是 MySQL 5.7.44，8.4 仅作兼容回归；已有 5.7 不必为了这个练习升级。

```text
ai-after-sales/
├── frontend/   # 原生 HTML/CSS/JS，打成静态资源 JAR
├── backend/    # Spring Boot MVC、Security、JDBC、Flyway、MySQL
├── scripts/    # 用实际 HTTP 跑一笔模拟退款
└── docs/
```

## 本地运行（JDK 21 + Docker Compose）

1. 复制 `.env.example` 为 `.env`，填入独立的 `MYSQL_PASSWORD`、`MYSQL_ROOT_PASSWORD` 和 `DEMO_PASSWORD`。演示口令要求不少于 8 字符且不超过 72 UTF-8 字节。`.env` 只给 Compose，不会自动给 Maven/Java 加载。
2. 启动数据库：`docker compose up -d --wait mysql`。端口默认只绑定本机。首次启动后 Flyway 自动迁移。
3. 构建并启用 dev 配置。示例命令中的占位符替换成与 `.env` 一致的值；不要提交口令。

### Windows PowerShell

```powershell
.\mvnw.cmd -B -DskipITs package
$env:MYSQL_PASSWORD = '<本地应用数据库口令>'
$env:DEMO_PASSWORD = '<本地演示口令>'
java -jar backend/target/backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

### Bash

```bash
./mvnw -B -DskipITs package
read -rsp 'MySQL password: ' MYSQL_PASSWORD; echo; export MYSQL_PASSWORD
read -rsp 'Demo password: ' DEMO_PASSWORD; echo; export DEMO_PASSWORD
java -jar backend/target/backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

浏览器打开 `http://127.0.0.1:8080/`。如修改 MySQL 端口或库名，同时设置 `DB_URL`，并保留 JDBC 的 UTC 参数。默认只绑定本机；不要把 dev 演示账号暴露到公网。启动后可访问 `/actuator/health`。

## 已有 MySQL 5.7（不需要 Docker）

用有权限的账号在 **5.7.44** 实例上新建专用空库，不使用现有业务库：

```sql
CREATE DATABASE after_sales CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

用该库专属的账号配置 `MYSQL_USER`、`MYSQL_PASSWORD` 和 `DEMO_PASSWORD`，再运行上面的 Maven 构建与 JAR 启动命令。PowerShell 中，数据库地址示例：

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/after_sales?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true'
```

Flyway 对空库自动应用兼容基线；已经执行过 V1 或 B1 的数据库保留原迁移，只追加 Outbox 索引，不修改服务器全局设置，也不需要 SUPER 权限。请勿对已有业务库开启 `baseline-on-migrate`。新库建表显式使用 InnoDB / utf8mb4，金额列使用 5.7 支持的 `BIGINT UNSIGNED`；退款金额仍由 Java 读取订单实付并校验，不靠 5.7 不执行的 `CHECK`。退款 Worker 使用 5.7 可用的短行锁事务，网关调用在锁释放后执行。不要把 MySQL 8.4 的数据卷换成 5.7 镜像使用。若想用 5.7 镜像另起完全隔离的演示实例，使用默认的 `MYSQL_IMAGE=mysql:5.7.44`，另设新的 Compose 项目名、数据卷和独立端口。

### 演示账号与订单

| 用户名 | 职责 | 数据 |
|---|---|---|
| `a1` | 客户 | 订单 **1001** 可申请；**1003** 已超期 |
| `a2` | 客户 | 订单 **1002** 可申请；不能读取 1001 |
| `s1` | 店铺 A 客服 | 可审批店铺 A 工单 |
| `s2` | 店铺 B 客服 | 不可查看或审批店铺 A 工单 |

口令为首次初始化时配置的 `DEMO_PASSWORD`。前端可用同一窗口分别登录两个角色，也可用另一浏览器会话独立登录。申请后记下工单 ID，审批返回「待退款」，稍后刷新为「已退款」。也可运行 `python scripts/demo.py`，脚本使用两套 Cookie、真实 CSRF 和两套角色走完一次流程。演示数据不自动覆写；同一明细成功退款后不能再退。重跑需使用另一个未退款明细或另建临时演示库，勿重置本地已有数据。首次种子时间基于启动时钟；本地已有演示库不刷新签收时间。

## 验证

- `./mvnw -B verify`（Windows：`.\mvnw.cmd -B verify`）执行单元与真实 MySQL 集成测试。默认通过 Testcontainers 创建一次性 MySQL 5.7.44；用 `M1_TEST_MYSQL_IMAGE=mysql:8.4` 可跑兼容回归，需要 Docker。使用其他一次性 MySQL 5.7.44 或 8.4 时可设 `M1_TEST_JDBC_URL`、`M1_TEST_DB_USER`、`M1_TEST_DB_PASSWORD`；外部测试库名必须是 `after_sales_it`；测试会清空该库中的售后测试表，**严禁指向业务库**。
- `-DskipITs` 只跳过集成测试，供本地打包，不能作为完整验收记录。
- CI 在 Ubuntu 上分别对 MySQL 5.7.44 和 8.4 执行 `verify`，不启动 AI、Qdrant 或 Redis。测试覆盖登录与 CSRF、权限、重复提交、审批竞争、网关成功后崩溃恢复。
- `REFUND_REVIEW` 表示需要人工核查，不等同于失败或退款完成。M1 不开放任意重放／人工强制退款接口。

## SQL 开发约定

后续迁移与业务查询以 MySQL 5.7 为下限，不使用 `SKIP LOCKED`、CTE、窗口函数或仅 MySQL 8 可用的排序规则／约束。旧库已应用的 Flyway 脚本不回改；新变化用后续版本迁移。

## 设计文档

[完整方案](docs/development-plan.md) · [M0–M1 开工清单](docs/m0-m1-backlog.md) · [数据设计](docs/domain-and-storage.md) · [API 与验收矩阵](docs/api-and-acceptance.md)

技术栈：JDK 21、Spring Boot 4.2.0、MySQL 5.7.44（8.4 兼容回归）。Spring AI 2.1.0 从 M2 开始引入。
