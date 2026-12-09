# 伴语工程验收

## V1.2 冻结验收

本机 Java 43 项通过，含 PostgreSQL/Redis 集成测试，无跳过。JaCoCo 行 342/373，分支 104/129。Python 50 项、Vue 8 项通过，TypeScript、Lint 与生产构建通过。独立浏览器两条完整用户旅程通过，共 103 项。首轮注册因旧 Redis 密码不匹配失败；使用 56412 专属实例后重新执行全套通过。付费评测、浏览器验收与工程单测分别计数。

首次百炼确认的意图与求助召回达到目标。候选检索指标、少量非预期引用和待审的语义质量限制最终结论。Windows 缺少可用百炼密钥，LOCAL_REAL_MODEL 为 BLOCKED。DeepSeek 缺少独立凭据。人工审核开放，PUBLIC_RELEASE 为 NO-GO。最终 SHA 复验记录与本机演示结果汇总到 V1.2 草稿 PR。[专项报告](V1_2_AGENT_QUALITY_REPORT.md) · [逐版本验收分支](https://github.com/zuiaiyenai/emotion-companion/pulls)

V1.1 最终指标、分项结论和复跑入口见[专项优化报告](V1_1_OPTIMIZATION_REPORT.md)。

## V1.0 独立工程验收

本轮从 `003afb3f44bdad3a01c19c58330a25d7fe786801` 开始。Windows 演示采用 Mock、真实 BGE、PostgreSQL/pgvector 与 Redis。百炼使用单独的手动工作流。按提交查询的工程 CI、质量、SSE 运行号及最终结论登记在 PR #1，便于从同一 SHA 找到日志和归档。[当前验收 PR](https://github.com/zuiaiyenai/emotion-companion/pull/1)

| 门禁 | 结论 | 证据或阻塞 |
|---|---|---|
| CODE_AUDIT | PARTIAL | 完成三端源码核查和下列回归。开放问题包括域外误召回、危机识别覆盖范围，以及待人工核对的引用语义。 |
| LOCAL_REAL_MODEL | BLOCKED | Windows 进程、用户、机器环境和项目配置均未发现本机百炼凭据。仓库 Actions Secret 仅在获准的云端工作流中使用。 |
| DEMO_ACCEPTANCE | PASS | 专属本机端口 15185 的真实浏览器交互通过。桌面及 390×800 移动视口，Mock + 本地知识库。 |
| GITHUB_DELIVERY | PARTIAL | 源码通过验收分支和草稿 PR 交付。许可、隐私与安全审核待签核，正式合并及版本标签待定。 |
| PUBLIC_RELEASE | NO-GO | 面向真实用户开放仍需评审固定危机文案、漏判风险、模型数据条款、引用语义及知识许可。 |

## 起点与核验方法

原有三个工作流的 head SHA 均为上述起点。工程 CI 运行三端测试、原生检索、浏览器旅程、故障恢复及容器启动；百炼质量运行握手、种卡、合成问题和归档；SSE 单轮经过前端代理写入数据库。本轮重新执行测试，以 PR 最新 SHA 核对云端结果。[历史工程](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48065604117) · [历史质量](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48065629027) · [历史 SSE](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48065636913)

## 缺陷、影响及回归

P0 表示需要立即停止交付的已确认故障。本次受检路径中没有发现 P0。以下定位均相对仓库根目录，可用文件名与方法名复查。回归采用合成账号与测试夹具。

| 级别 | 位置、触发条件与影响 | 处理与验证 |
|---|---|---|
| P1 | `agent/companion_agent/model.py::explicit_danger` 原先只要前文提到作品就可能跳过用户自述的明确危险。 | 只认可紧邻表达的引语归属。用“作品情境后自述”和“作品人物引语”两类用例验证支持和普通路由。 |
| P1 | `backend/.../AgentClient.java::stream, checked` 内部服务返回草稿后断开、终止正文不同或携带未登记编号时，草稿曾可先到浏览器。 | 核对终止正文、模式、编号、来源 URL 后再发送可见正文。AgentClientTest 覆盖提前结束和四类无效终止结果。 |
| P1 | `web/src/App.vue::expired, openMemories, send, saveMemory` 会话改变后，迟到的列表、流或保存响应曾可回写旧状态。 | 清除草稿与局部回复，应用结果前比较登录身份。浏览器测试延迟已提交的记忆响应，退出、再次登录并编辑新草稿，释放后仍只有一条记忆，新草稿保留。 |
| P2 | `compose.app.yaml` 的默认开发连接兼做数据库迁移，在线 Java 进程权限过宽。 | `infra/provision-runtime.sql` 提供专用业务角色；迁移完成后由业务角色运行。CI 核对真实连接、角色属性、知识表写权限及业务 smoke。默认本地迁移模式仍需部署者显式切换。 |
| P2 | `scripts/managed-process.ps1::Get-CompanionProcess` Windows 对进程开始时间的不同表示会影响再次启动和停止时的身份判断。 | 用 CIM 的可执行路径与创建时间共同核对，保留对旧记录的兼容。项目临时端口启动、停止与独立演示进程分别核验。 |
| P2 | `backend/.../StoreIntegrationTest.java` 继承本机其他工程的 Spring profile 时，真实集成用例尝试加载 MySQL 驱动。 | 测试类指定伴语配置文件和默认 profile；在原系统环境下使用专属 PostgreSQL、Redis 重新执行。 |
| P2 | `agent/companion_agent/knowledge.py::PgVectorRetriever.search` 独立域外问题 17/32 有过阈值候选，含压力传感器及鞋码问题。 | **开放**。当前开发集选出 0.45，独立集仅用于诊断；保留冻结回归以及人工引用语义审核。 |
| P2 | `agent/companion_agent/model.py::MockModel.classify` 明确请求推荐小练习、有情绪词但未说“怎么做”时，Mock 演示曾只倾听。 | 补充限定对象的求助表达，Agent 测试分别断言请求练习有来源、请求推荐小说不检索。 |
| P2 | `web/src/api.ts::streamTurn` 收到单独的 done 或其他轮次的 done 时，浏览器原先会提前结束读取。 | 记录 accepted 的轮次 ID，要求先收到正文并核对终止轮次。三条 Vue 回归分别覆盖正文先于受理、无正文结束、结束轮次不同。 |
| P3 | `scripts/performance.py::measure` 曾在收到 delta 事件名时记录首字，可能早于正文。评测旧字段也容易将域外误召回读作正向召回。 | 改读非空 data.text，校验结束帧 turnId，并将域外指标改名。按新口径实测，保留成功数、拒绝数及库内状态。 |

[Java 校验器](../backend/src/main/java/com/emotioncompanion/AgentClient.java) · [回归夹具](../backend/src/test/java/com/emotioncompanion) · [事务与 SSE](ARCHITECTURE.md) · [浏览器回归](../web/e2e/companion.spec.ts)

## 源码审计范围

- **身份与数据隔离**。Spring Security、BCrypt、Redis Session、同源请求及 CSRF token。控制器从认证主体取用户，Mapper 用绑定参数约束会话、消息、记忆及原消息归属。Vue 模板按文本渲染回复，点击来源使用经过校验的 URL。HTTP smoke、Redis 过期、并发和跨用户测试覆盖实际接口。
- **事务与失败**。会话行锁、客户端 ID 唯一约束、每会话单个生成中轮次以及每轮角色唯一约束共同保证一致性。Java 在受理与完成事务间调用 Agent，助手写入失败会回滚。浏览器断流后从历史恢复。CI 在专属容器核对 Redis 与数据库恢复。
- **Agent 与隐私**。FastAPI 内部接口检查 Bearer 凭据并限制请求结构。LangGraph 先检查风险，再按意图选择检索。检索为空或失败时进入通用支持路径。记忆和知识作为输入数据，建议分支只接受候选卡编号。分类服务失败使用固定支持回复。追踪日志主要记录标识、类别、耗时与用量。文本模型对提示操纵及未列举危机表达的行为仍需评测。
- **来源与公开边界**。逐卡保留归属及条款。五张 WHO 改编卡注明非官方改编和 CC BY-NC-SA 3.0 IGO，NIMH 文字保留出处。本机扫描时的 127 个已跟踪文件及 223 个历史 blob 未命中常见私钥、GitHub、云访问键及 sk 前缀模式。扫描覆盖格式有限。截图使用合成内容、遮罩账号。仓库未设统一代码授权，人工许可结论留空。[第三方说明](REFERENCE_PROJECTS.md) · [知识署名](../agent/knowledge/NOTICE.md) · [人工审核](SAFETY_REVIEW_CHECKLIST.md)

## 复验与演示

[本机演示](http://127.0.0.1:15185) · [IDEA、PyCharm、Docker 与本机百炼配置](DEPLOYMENT.md) · [五分钟脚本与 11 张截图](DEMO_SCRIPT.md) · [30 道面试题](JAVA_AI_INTERVIEW_GUIDE.md) · [STAR 素材](RESUME_BULLETS.md)

运行说明列出本机凭据的掩码输入方法。当前机器的 Docker Linux 引擎不可用，本机演示使用专属原生实例；Docker 冷启动、低权限运行及备份恢复由 Linux CI 执行。Windows 已按共享 IDE 配置的实际入口启动三端。IDEA 窗口启动曾被操作系统取消，两款 IDE 中亲手点 Run 的体验未完整验证。DeepSeek 复核工具返回缺少独立审查凭据，未形成外部复核意见。



## 实测测试数与覆盖率

| 测试入口 | 基线 | 本轮通过 | 净增 |
|---|---:|---:|---:|
| Maven / JUnit（含参数实例） | 7 | 21 | 14 |
| Python / pytest | 23 | 27 | 4 |
| Vue / Vitest | 2 | 5 | 3 |
| Playwright 连续场景 | 1 | 2 | 1 |

Java 使用 JDK 21 clean verify 并启用 COMPANION_IT；6 个真实数据服务用例全部执行。JaCoCo 行覆盖率为 **222/350（63.43%）**，分支为 **66/124（53.23%）**。下表统计本机 JUnit 进程，浏览器及单独启动的服务进程没有合并覆盖率。

| 类 | 行 | 分支 |
|---|---:|---:|
| ChatStore | 60/75（80.0%） | 23/36 |
| AgentClient | 61/82（74.4%） | 36/62 |
| ChatStreaming | 27/52（51.9%） | 3/10 |
| RateLimit | 13/13（100%） | 4/4 |
| AuthController | 5/19（26.3%） | 0/2 |
| ChatController | 6/23（26.1%） | 无条件分支 |

浏览器的第二个场景通过真实 API 准备 21 轮，核对从 40 条增至 42 条的分页，并使用实际停止按钮验证刷新恢复。首次复跑的注册请求碰到同地址压测的 60 秒限流窗口，复验在窗口过后完成。独立测试库校验了助手插入失败、相同 ID 不同正文、不同消息并发冲突和记忆归属。Redis 断连与无计数使用可控夹具验证业务错误码，服务重启与会话过期另由隔离 CI 实测。

## 检索、稳定性与云端证据

独立集 Recall@1 为 18/20，Recall@3 为 20/20，MRR@3 为 0.942，域外误召回为 17/32。固定集 30/30 与旧盲测正例 12/12 均排第一。所有指标按 0.45 阈值计算。压测采用有界线程池和单独的合成会话，10 用户持续 900.015 秒完成 1,500/1,500，首字 P95 71.12 ms、完整 P95 75.01 ms；50 用户突发中 33/50 返回 503。四组实际失败与库内状态相符。[检索评测](RAG_EVALUATION_REPORT.md) · [Mock 压测](PERFORMANCE_REPORT.md)

本机 Maven、Agent、Vue 与浏览器的实际结果如上。云端真实模型按 62 个合成质量问题和 1 个动态生成的建议问题分别验收。传输脚本核对 accepted、delta、done 的顺序、轮次 ID、可见正文与持久化内容，以及真实来源。最终运行编号和结论跟随 PR 头提交登记，避免报告中的旧 SHA 被误作当前结果。[工作流](../.github/workflows/real-model.yml) · [最终 PR](https://github.com/zuiaiyenai/emotion-companion/pull/1)
