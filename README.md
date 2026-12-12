# 伴语

中文文字陪伴应用。Vue 提供聊天界面。Spring Boot 负责账号、会话与业务写入。FastAPI 内部服务通过 LangGraph 判断意图、检索公开知识并生成回复。

首版用于个人开发和演示。默认使用模拟模型。启用百炼后，生成所需的当前消息、近期对话和已启用的记忆会发给模型服务。

## 试试两种对话

下面是两组演示输入。可以用它们观察意图判断和知识检索如何影响回复。

| 输入示例 | 观察重点 |
| --- | --- |
| 「今天面试没过，有点难受，只想找人说说。」 | 回复是否先回应感受，尊重用户只想倾诉的意愿？ |
| 「面试前总是很紧张，有没有一个现在就能做的放松练习？」 | 启用检索后，能否结合知识卡给出具体步骤？ |

**本地体验**　默认模拟模型可用于检查注册、会话和消息收发。评估回答质量时，请记录实际模型和检索配置。

**数据边界**　尝试外部模型时建议使用虚构对话。可以先查阅[知识卡来源与许可](agent/knowledge/NOTICE.md)，再按下文步骤启用检索和模型服务。

## 本地启动

在仓库根目录运行以下 PowerShell 命令。需要 Docker Compose、JDK 21、Maven、Python 3.12 和 Node.js 18.20 或更新版本。建议使用受支持的 Node.js LTS。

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

IDEA 打开 backend/pom.xml，运行 CompanionApplication。PyCharm 打开 agent，选择仓库根目录的 .venv，运行模块 uvicorn，工作目录设为 agent。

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
