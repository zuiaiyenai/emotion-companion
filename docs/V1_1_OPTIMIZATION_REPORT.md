# 伴语 V1.1 专项验收

本轮基线为 `0091339d1cd7087d2cd0e34241177cc5c534c04b`，分支为 `feat/emotion-companion-v1.1`。Windows 演示入口为 http://127.0.0.1:15195，调用 Java 18185、Python 18115 和本地 BGE/pgvector。全程使用合成账号和问题。

| 项目 | 结论 | 验收依据 |
|---|---|---|
| RAG_ACCEPTANCE | PARTIAL | 首次冻结集 Recall@3 为 39/40、域外误召回 9/60。新独立确认集 Recall@3 为 28/30（93.33%，目标 95%）、域外误召回 9/50、正例完全拒绝 1/30。两组 Mock 最终分别对 8/40、1/30 个正例给出预期资料。 |
| JAVA_TEST_ACCEPTANCE | PASS | 40 项通过、0 跳过。包含 6 项真实存储集成和 3 项真实 HTTP/数据库/Redis 集成，HTTP 测试使用可控 Agent 替身注入异常。 |
| LOAD_ACCEPTANCE | PASS | 四个隔离 Mock 场景均按请求与持久化结果对账。繁忙拒绝发生在创建轮次前，保留有限容量。 |
| LOCAL_REAL_MODEL | BLOCKED | 本机进程、用户、机器环境和项目 .env 缺少 DASHSCOPE_API_KEY。安全配置见部署说明。 |
| BROWSER_ACCEPTANCE | PASS | 两条隔离浏览器旅程通过，包含桌面/移动视口、登录退出、来源、记忆跨会话与跨账号、断流恢复、繁忙退避及同 ID 手动重试。 |
| GITHUB_DELIVERY | 见分支检查 | 最终提交与运行结果登记在[专项草稿 PR #2](https://github.com/zuiaiyenai/emotion-companion/pull/2)。原 PR #1 保持 V1.0 基线。 |
| PUBLIC_RELEASE | NO-GO | 危机文案、隐私条款、知识资料许可、合成标签和引用适用性仍需相应人工审核。 |

## Java 与前端

| 类 | 行覆盖 V1.0 → V1.1 | V1.1 分支 |
|---|---|---:|
| 全部 | 222/350 → 334/359（93.04%） | 100/124（80.65%） |
| ChatStreaming | 27/52 → 57/59 | 7/8 |
| AgentClient | 61/82 → 71/82 | 47/62 |
| ChatStore | 60/75 → 72/75 | 30/36 |
| AuthController | 5/19 → 19/19 | 2/2 |
| ChatController | 6/23 → 22/23 | 无条件分支 |
| RateLimit | 13/13 → 13/13 | 4/4 |

Java 从 21 项增至 40 项，Python 从 27 项增至 34 项，Vue 从 5 项增至 8 项。另有 2 项增强的浏览器旅程，合计 84 项，净增 29 项。覆盖率来自本次 clean verify 的 JaCoCo；单独进程运行的浏览器、压测和手工探针没有计入。负面协议组合、个别异常清理路径仍有未覆盖分支。[HTTP 回归](../backend/src/test/java/com/emotioncompanion/ChatHttpIntegrationTest.java) · [SSE 回归](../backend/src/test/java/com/emotioncompanion/ChatStreamingTest.java)

数据库短事务管理轮次受理与完成。执行器保留 8 个工作线程和 8 个队列位置。受理失败会取消已预留的工作，执行器饱和则返回含 Retry-After 的 503。JDK HttpClient 在 Bean 内复用，连接超时 3 秒，流请求配置 50 秒；Python 流处理设 45 秒期限，Servlet SSE 为 60 秒。Hikari 获取连接超时 4 秒。Redis 按用户每分钟最多允许 15 次聊天尝试。同一会话仍受活动轮次唯一约束。测试验证不同用户、同会话、同 ID、回滚和超时场景。[负载明细](PERFORMANCE_REPORT.md) · [存储并发测试](../backend/src/test/java/com/emotioncompanion/StoreIntegrationTest.java)

浏览器通过真实 Vue、Java、Python 和数据库验证日常聊天、倾诉、引用及记忆。一次回归中 Agent 处理 32 个请求，其中一次进入检索。浏览器端定向模拟繁忙响应和丢失尾帧，以便稳定检查恢复交互；真实 503 由并发 HTTP 测试和压测独立覆盖。截图隐去了账号。[繁忙状态截图](screenshots/service-busy-v11.png)

## RAG 与安全边界

固定题、原盲测、V1.0 独立集及知识卡与基线一致。旧独立集域外误召回从 17/32 降为 2/32。两批共 11 条带来源的回复均含登记卡原文；新确认集其中一条出现于域外题，一条用于正例却选错卡。自动检查只能证明可追溯。确认集 Recall@3 较旧策略少命中 1 个，域外误召回从 40/50 降到 9/50，保留该权衡并停止调参。Mock 较保守的求助判断会漏掉口语正例。真实模型在 Windows 的表现和临床适用性均未验收。[逐集指标与误差分析](RAG_EVALUATION_REPORT.md)

业务查询按认证主体绑定参数，Spring Security/CSRF 与 Redis 登录态继续生效。Vue 使用文本渲染。知识检索使用只读账号，来源从选中的已登记候选构建，Agent 内部令牌与数据库凭据从环境注入。变更没有新增 Flyway 迁移、三方运行依赖或外部知识材料。日志核对限于本次变更内的错误码、异常类型与轮次编号。Git 扫描按已知凭据格式和本机项目凭据比对。五张 WHO 改编卡继续适用 CC BY-NC-SA 3.0 IGO。[知识许可](../agent/knowledge/NOTICE.md) · [人工审核](SAFETY_REVIEW_CHECKLIST.md)

## 复跑

1. 依据部署说明启动项目专用 PostgreSQL/pgvector、Redis。准备 Java 21、项目 Python 3.12 环境、本地已校验 BGE 与已种入的 20 张卡。凭据仅注入相应进程。[部署说明](DEPLOYMENT.md)
2. 本机设置 `COMPANION_IT=true`，并为专用库配置 DATABASE_URL、项目 Redis 及凭据。在根目录执行 `mvn -f backend/pom.xml clean verify`。JaCoCo 输出位于 `backend/target/site/jacoco/`。
3. 在 `agent` 运行 `python -m pytest -q`、`python -m companion_agent.quality --provider mock --output ../.artifacts/quality.json`。检索开发、冻结评测命令见[检索报告](RAG_EVALUATION_REPORT.md)。
4. 在 `web` 执行 `npm ci`、`npm run lint`、`npm test`、`npm run build`。设置 WEB_URL 指向本次演示地址，运行 `npm run e2e`。本机使用隔离的 Playwright Edge 会话。
5. 压测使用独立 companion_audit_ 数据库、匹配的 Agent 与业务服务地址及合成账号，按[压测说明](PERFORMANCE_REPORT.md)复跑。分位数随负载变化。

DeepSeek 复核接口返回“未配置 DeepSeek Key”。本轮结论基于源码、自动化测试和运行记录，人工审核仍开放。
