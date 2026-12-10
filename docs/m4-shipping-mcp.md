# M4：独立物流 MCP

`mcp-shipping-server` 是独立 JVM 进程，不依赖 `backend`、MySQL 或模型密钥。使用 Spring AI 2.1.0 WebMVC MCP Server，走 **Legacy Streamable HTTP**，不是旧式 /sse，也不是无状态的 Modern MCP。

## 在 IDEA 单独运行、单独测试

1. 从根 `pom.xml` 导入并刷新 Maven，项目 JDK 选 21。
2. 选运行配置 **Shipping MCP Server**。默认仅监听 `127.0.0.1:9091`，MCP 地址 `http://127.0.0.1:9091/mcp`。
3. 在 `ShippingMcpProtocolTest` 点击绿色箭头，或选模块的 Maven **test**。测试自行在随机端口启动 Spring Boot，不要先手动启动服务。

终端也能运行（Windows 用 `mvnw.cmd`，PowerShell 可加 `.\`）：

```bash
./mvnw -pl mcp-shipping-server verify
./mvnw -pl mcp-shipping-server spring-boot:run
```

## 协议与数据

客户端首先 POST `initialize`，读取响应头 `Mcp-Session-Id` 和协商后的协议版本；后续请求携带该会话和 `MCP-Protocol-Version`。发送 `notifications/initialized` 后可以调用 `tools/list` 与 `tools/call`。POST 接收头为 `Accept: application/json, text/event-stream`，请求体格式为 `Content-Type: application/json`。

唯一工具 `track_shipment` 的参数是由调用端完成归属校验的正整数业务订单 ID（不是订单编号字符串或商品明细 ID）：

```json
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"track_shipment","arguments":{"orderId":1001}}}
```

工具将物流对象编码在一个 MCP `text` 内容项中，读取 `result.content[0].text` 后解析其中的 JSON：

```json
{"orderId":1001,"status":"IN_TRANSIT","detail":"已从上海分拨中心发出"}
```

| 订单 ID | 状态 | 数据 |
|---|---|---|
| 1001 | `IN_TRANSIT` | 已从上海分拨中心发出 |
| 1002 | `DELIVERED` | 包裹已签收 |
| 其它正整数 | `NOT_FOUND` | 暂无物流记录 |

这些是可复现的模拟数据，不接真实物流。工具不修改订单，不读地址或联系人。默认绑定回环地址，不对浏览器或互联网直接暴露。MCP 会话和 `readOnlyHint` 不等于业务授权；真实部署替换数据源后仍须在后端校验订单归属，并对跨机服务配置认证、网络访问控制和 TLS。服务超时与无物流记录应区分，不能把“查不到”当作“未发货”。

协议测试走真实 HTTP，覆盖握手、工具清单和整数参数定义、两条模拟结果、无记录和非法订单 ID。无需模型、数据库或 Docker。

## 与客服后端联调

给 **AI After Sales (dev)** 私有运行配置设置 `SHIPPING_MCP_URL=http://127.0.0.1:9091/mcp`，并运行两个进程。客户登录后在智能客服问「查一下 A-1001 的物流」；也可在 HTTP 客户端带 JWT 请求 `GET /api/v1/orders/1001/shipment`，后者不需要模型。后端以登录用户和本人订单为准，只把确认后的业务订单 ID 传给 MCP；不会把远程 MCP 工具直接暴露给模型。

未配置地址、调用超时或响应无效，都返回 `SHIPPING_UNAVAILABLE`（HTTP 503）；无记录则是正常响应中的 `status: NOT_FOUND`。关闭 MCP 后，查单、退款资格和人工接管不受影响。每次查询按需连接，重启 MCP 后下一次查询即可恢复。
