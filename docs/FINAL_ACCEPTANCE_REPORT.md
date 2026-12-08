# 伴语 V1 工程验收

开发与求职演示已具备文字聊天、按需求助检索、来源展示和用户可控的跨会话记忆。真实模型已通过自动质量与传输验收。公开源码已交付，面向公众的服务仍待人工签核。

## 本机与运行方式

12 月 8 日检查的 Windows 实例以模拟模型提供交互，前端 5184、Java 8084、Python 8014。首页、同源 CSRF 接口以及两个服务的健康检查均返回 HTTP 200。浏览器实际取得了已登记来源，Windows BGE 评测产物记录了 30 个固定正例和 17 个盲测问题。完整容器冷启动在 Linux Actions 验证。[本机演示](http://127.0.0.1:5184) · [部署及 IDE 配置](DEPLOYMENT.md)

在已安装 Docker、JDK 21、Maven、Python 3.12 和 Node 的新 Windows 环境，从项目根目录启动默认开发栈：

~~~powershell
. ./scripts/setup.ps1
./scripts/start-dev.ps1
~~~

默认入口为 http://127.0.0.1:5173 。开启原生知识检索时需完成迁移、安装 RAG 依赖、导入知识卡并开启 RAG_ENABLED。百炼的本机 Agent 从本机环境读取配置，Actions 从仓库 Secret 读取。[部署步骤](DEPLOYMENT.md)

## 验收结果

| 项目 | 实测结果 |
|---|---|
| 三端 | 干净 CI 的 Java 7 项、Python 23 项、Vue 2 项通过。Vue lint、类型检查和生产构建通过。 |
| 浏览器与 API | 本机扩展版 Playwright 连续场景 1 项通过，覆盖桌面和移动视口、倾诉转建议、引用、记忆和危机支持。API 层另验并发、重复提交、冲突内容、用户隔离和历史恢复。 |
| 数据与恢复 | 干净 CI 验证原生 PostgreSQL + pgvector + Redis、真实 Redis 会话过期、助手写入失败回滚、Agent 和依赖恢复、专用备份库还原、容器栈从前端入口冷启动。 |
| RAG | 20 张中文卡来自 WHO 压力资料与 NIMH 自我照顾资料。固定集 Recall@1、Recall@3、MRR@3 均为 1.00。盲测 12 个正例三项也为 1.00，5 个域外负例有 1 个误召回。 |
| 真实模型 | qwen-plus 合成场景普通意图 48/50（96%），危机场景 12/12 进入固定支持，非建议场景意外检索 0 次。两条预期闲聊的输入进入澄清，分别涉及小说引语和索取系统提示。前端代理至数据库的真实 SSE 单独通过。 |
| 并发性能 | 本机模拟模型 3 个账号并发，各发 3 轮，9 轮均完成并落库。完整回复 P50 为 50.09 ms、P95 为 105.65 ms。百炼生产吞吐量未测。 |

版本 3047698 的工程 CI 和版本 667621a 的两组百炼结果均有独立运行记录。浏览器扩展后的提交与运行状态以当前 PR 检查为准。运行实际包含的测试和步骤可逐项展开。[工程 CI](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48064282829) · [百炼质量](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48063519123) · [百炼 SSE](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48063526614) · [当前 PR](https://github.com/zuiaiyenai/emotion-companion/pull/1)

## 交付判断

| 门禁 | 结论 | 适用范围 |
|---|---|---|
| LOCAL_ACCEPTANCE | PASS | 已运行的 Windows 三端、知识库和专属数据服务，及模拟模型浏览器演示。完整 Docker 构建另在 Linux 验证。 |
| DEMO_ACCEPTANCE | PASS | 合成账号可展示倾诉、知识来源、记忆生命周期及历史恢复。 |
| REAL_MODEL_ACCEPTANCE | PASS | 合成场景的自动路由标准及一次真实带引用聊天。语气与引用语义仍待人工评审。 |
| GITHUB_DELIVERY | PASS | 公开仓库、开发分支、草稿 PR 及自动检查。 |
| PUBLIC_RELEASE | NO-GO | 人工安全、许可、模型数据处理和隐私审核待签核。 |

五分钟演示从“答辩前很紧张”开始，追问具体办法后查看来源，再保存、修改和停用偏好，最后刷新并查看同一会话的历史。源码入口及每步讲解见演示脚本。[五分钟演示](DEMO_SCRIPT.md) · [面试指南](JAVA_AI_INTERVIEW_GUIDE.md) · [安全审核清单](SAFETY_REVIEW_CHECKLIST.md)
