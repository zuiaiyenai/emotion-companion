# 伴语

V1.2 演示支持区分倾诉、自我照顾求助和域外任务。Windows 演示为 Mock + BGE，真实 qwen-plus 证据来自合成对话。新冻结集首次百炼确认的预期引用为 34/40，独立检索前三命中 33/40。可从下列报告复核样本、来源及未达标项。[质量报告](docs/V1_2_AGENT_QUALITY_REPORT.md) · [本机启动](docs/DEPLOYMENT.md)

中文文字陪伴应用。Vue 提供聊天界面。Spring Boot 负责账号、会话与业务写入。FastAPI 内部服务通过 LangGraph 判断意图、检索公开知识并生成回复。

首版用于个人开发和演示。默认使用模拟模型。启用百炼后，生成所需的当前消息、近期对话和已启用的记忆会发给模型服务。

## 工程验收

V1.1 包含冻结集检索对照、Java 真实库测试与繁忙重试。Windows 演示为 Mock + 真实 BGE/pgvector。百炼密钥可通过 PyCharm 环境或受掩码的终端输入配置。[V1.1 专项报告](docs/V1_1_OPTIMIZATION_REPORT.md) · [安全配置](docs/DEPLOYMENT.md)

最新测试、缺陷和未完成的审核见 [独立验收报告](docs/FINAL_ACCEPTANCE_REPORT.md)。早期里程碑见 [实施进度](docs/IMPLEMENTATION_PROGRESS.md)。架构、数据和接口见 [系统架构](docs/ARCHITECTURE.md)、[数据库](docs/DATABASE_DESIGN.md)、[HTTP 契约](docs/API_DESIGN.md)。检索质量见 [原生 pgvector 实测](docs/RAG_EVALUATION_REPORT.md)。运行方式见 [部署说明](docs/DEPLOYMENT.md)。求职演示见 [五分钟演示](docs/DEMO_SCRIPT.md) 和 [面试题](docs/JAVA_AI_INTERVIEW_GUIDE.md)。

## 本地启动

在仓库根目录运行以下 PowerShell 命令。需要 Docker Compose、JDK 21、Maven、Python 3.12 和 Node.js 22.13 或更新的 LTS 版本。建议使用受支持的 Node.js LTS。

1. 从项目根目录在每个开发终端先运行 `. ./scripts/setup.ps1`。首次运行会在忽略文件 `.env` 中生成独立随机凭据；已有旧测试库须使用匹配的旧账户或单独迁移。启动本项目的数据服务。PostgreSQL 和 Redis 分别绑定本机的 55432 和 56379。Java 第一次启动会执行 Flyway 迁移。

       docker compose up -d --wait
       mvn -f backend/pom.xml spring-boot:run

2. 在另一终端启动 Python Agent。此时可以用模拟模型验证账号和对话链路。

       python -m venv .venv
       ./.venv/Scripts/python.exe -m pip install -r agent/requirements.txt
       Set-Location agent
       ../.venv/Scripts/python.exe -m uvicorn companion_agent.main:app --host 127.0.0.1 --port 8010

3. 在第三个终端启动 Vue。打开终端显示的地址，注册一个本地演示账号。

       Set-Location web
       npm ci
       npm run dev

分 IDE 开发可使用仓库中的 Companion Backend 和 Companion Agent 共享运行配置，先按[部署说明](docs/DEPLOYMENT.md)选择专属端口。

## 打开 RAG 和百炼

Java 运行并完成迁移后，在仓库根目录另开终端。以下连接信息适用于默认 Compose 本地环境。

    ./.venv/Scripts/python.exe -m pip install -r agent/requirements-rag.txt
    Set-Location agent
    $env:KNOWLEDGE_WRITE_DSN = "postgresql://companion:$($env:POSTGRES_PASSWORD)@127.0.0.1:55432/emotion_companion"
    ../.venv/Scripts/python.exe -m companion_agent.seed_knowledge
    Remove-Item Env:KNOWLEDGE_WRITE_DSN
    ../.venv/Scripts/python.exe -m companion_agent.seed_knowledge --evaluate
    $env:RAG_ENABLED = 'true'
    ../.venv/Scripts/python.exe -m uvicorn companion_agent.main:app --host 127.0.0.1 --port 8010

启动新的 Agent 之前，先在旧 Agent 终端停止原进程。导入会下载 bge-small-zh-v1.5 的本地推理文件，也可以将 EMBEDDING_MODEL_PATH 指向已有的同款 FastEmbed ONNX 模型目录。内部 Agent 在运行时使用只读知识库账号，写入账号只供导入命令使用。知识卡所在文件逐条记录了来源与许可。

启用百炼时，在启动 Agent 的同一个终端将 AGENT_PROVIDER 设置为 qwen，并通过本机环境注入 DASHSCOPE_API_KEY。可用 QWEN_MODEL 选择模型，默认 qwen-plus。Java 和 Agent 使用同一个 AGENT_TOKEN，由 setup.ps1 生成。宿主端口和本机默认连接值见 compose.yaml 与 backend/src/main/resources/application.yml。

模型生成的正文经 Agent 完整校验后通过 SSE 发送。明确危机表达使用固定支持文本。该模式以审查为先，用户看见的增量事件不代表逐 token 转发。

## 验证

    mvn -f backend/pom.xml test
    ./.venv/Scripts/python.exe -m pip install -r agent/requirements-test.txt
    Push-Location agent
    ../.venv/Scripts/python.exe -m pytest -q
    Pop-Location
    npm --prefix web run build

本地服务启动后，可以用模拟模型执行端到端检查。脚本会在当前后端创建两个随机测试账号，先验证只读预览，再检查流式聊天、重复提交和记忆权限。运行前确认后端指向专用的演示数据库。

    python scripts/smoke.py
    python scripts/smoke.py --rag

改编知识卡的署名和再分发条款见 [知识来源说明](agent/knowledge/NOTICE.md)。

## 参考

- [心语](https://github.com/congde/emotional_chat)提供陪伴产品与知识库流程参考。
- [Giftia](https://github.com/wenbo-zhang1/giftia)提供 LangGraph 编排参考。

## 12 月独立审计与求职演示

开发机正在演示 **Mock + 真实 BGE/pgvector** 的文字聊天。使用本机配置可打开 http://127.0.0.1:15185 。在新机器使用项目的 IDEA/PyCharm 配置与 Docker 数据服务，请从部署说明的 prepare-ide 步骤开始。百炼的云端验收与本机密钥状态分别记录。[配置与启动](docs/DEPLOYMENT.md) · [最终审计](docs/FINAL_ACCEPTANCE_REPORT.md) · [五分钟演示](docs/DEMO_SCRIPT.md)

![桌面倾诉场景](docs/screenshots/listening.png)

跨会话记忆支持用户确认、修改、停用和删除。求助场景展示本轮实际采用的来源。独立集包含 20 个口语或多轮正例与 32 个域外问题，完整报告保留误召回和压力测试中的拒绝数。[RAG 来源截图](docs/screenshots/rag-source.png) · [测试数据](agent/knowledge/independent_v1.json) · [面试题](docs/JAVA_AI_INTERVIEW_GUIDE.md)
