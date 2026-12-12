# Windows 离线启动手册

## 本机演示，约一分钟启动

在 PowerShell 从仓库根目录运行。已准备本机依赖时直接运行最后一行。首次构建或源码变更先执行构建步骤。使用合成账号，禁止导入私人材料。

```powershell
Set-Location D:\code\emotion-companion
$env:JAVA_HOME = 'D:\java21'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$env:AGENT_PROVIDER = 'mock'
$env:DEEPSEEK_API_KEY = ''
$env:COMPANION_IT = 'false'
mvn -B -ntp -f backend/pom.xml package
Push-Location web
npm ci
npm run build
Pop-Location
.\.venv\Scripts\python.exe docs\v20-final\demo_windows.py --check
.\.venv\Scripts\python.exe docs\v20-final\demo_windows.py
```

--check 执行健康检查、代理、注册、登录、模式、预置卡片与退出后停止。正式演示去掉参数，在交互终端查看临时登录信息，打开 Web 后面的第一个 URL。不要共享终端或保存口令。登录后再共享浏览器窗口。回车结束。重新启动会产生全新的演示环境，不能用它展示原库恢复。

## 前置条件与目录

- 使用 PowerShell、Python 3.12、JDK 21、Maven 3.9、Node.js 22.13+、npm。前端使用 Vite preview 提供构建结果。Chrome E2E 另需安装用户目录版 Google Chrome 和本地知识模型。
- 启动器为当前 Windows 机器准备，使用 D:/java21/bin/java.exe、D:/redis/redis-server.exe 和仓库 .artifacts/pg16-vector 下的 PostgreSQL 16（bin、lib、share 及已匹配的 vector 扩展）。这些二进制、模型缓存、依赖和临时数据均不入库。新机器需先准备相同布局，或适配[脚本](../../harness/evidence/career-final/lab_snapshot.py)和[启动检查](demo_windows.py)中的本地路径。不要拿正式库做测试。
- 首次创建虚拟环境时在根目录执行以下命令。已有可用环境可以略过。依赖安装可能需要包仓库网络，演示不需要模型密钥。

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r agent/requirements-test.txt
```

## 启动器分步说明

1. [应用配置](../../backend/src/main/resources/application.yml) 接受环境变量。启动器动态生成本次密码和内部令牌，在 .artifacts/closing 下创建新目录，避开已有 .env、开发库与模型配置。目录含本地机密，不能分享。使用独立 PowerShell，勿继承自定义代理或 JVM 注入项。
2. PostgreSQL 经 initdb 指定 UTF8、SCRAM，pg_ctl 仅监听 127.0.0.1。创建 vector、knowledge 与读取角色，设置默认读权限。关闭后保留临时目录。Redis 只监听回环、要求密码、关闭定时快照。启动器不使用系统数据库服务。
3. Java 读取 DATABASE_URL、POSTGRES_USER、POSTGRES_PASSWORD、REDIS_HOST、REDIS_PORT、REDIS_PASSWORD、AGENT_URL、AGENT_TOKEN。运行 backend/target/companion-backend-0.1.0-SNAPSHOT.jar，显式指定 server.port 与 management.server.port 为同一动态端口。Flyway 自动建表。调度扫描在隔离环境缩短为 1 秒，默认 5 秒。
4. Python 在 agent 目录启动 uvicorn closing_lab:app --app-dir ../scripts --host 127.0.0.1 并指定动态端口。AGENT_PROVIDER 必须是 mock。此入口只提供固定回访选择与 Mock 聊天，RAG 关闭。普通 companion_agent.main:app 在 Mock 时不支持生成回访。两个入口都没有开放真实风格分析。勿误用默认模型。
5. Vue 在 web 目录运行 node node_modules/vite/bin/vite.js preview --strictPort --port 指定前端端口。BACKEND_URL 指向同一 Java。浏览器统一使用 127.0.0.1，登录态通过 Cookie 保存。

## 健康、停止和重启

把终端打印的两个服务 URL 分别填入以下交互提示，另开终端检查。

```powershell
$api = Read-Host 'Java URL'
$agent = Read-Host 'Agent URL'
Invoke-RestMethod "$api/actuator/health/readiness" -TimeoutSec 15
Invoke-RestMethod "$agent/health" -TimeoutSec 5
```

Java 就绪检查包括数据库和 Redis，不覆盖 Agent。登录后用同源 /api/agent/mode 验证 mock。启动器正常退出时依次停 Web、Agent、Java、Redis，再用 pg_ctl fast 停止该目录下的 PostgreSQL。若终端意外关闭，先核对本次目录、进程命令行及端口，勿按进程名批量停止。已有库重启验证使用下述 recover 命令，它会在一次测试里重新打开同一个 PGDATA。

## 重跑隔离验证

```powershell
$lab = 'harness/evidence/career-final/lab_snapshot.py'
.\.venv\Scripts\python.exe $lab java
.\.venv\Scripts\python.exe $lab recover
.\.venv\Scripts\python.exe $lab chrome
```

三个模式各自初始化新实例。java 要求 Maven 在 PATH，启用 COMPANION_IT。recover 要求已打包的 Java，使用专用回访模拟器。chrome 使用内置 Mock 和真实向量检索，需要先安装 agent/requirements-rag.txt、将 BGE small zh v1.5 的 ONNX 资产放入 agent/.cache/embeddings/bge-small-zh-v1.5，配置用户目录 Chrome。它会向新库写入 20 张公开知识卡。不要以关闭检索代替该用例。Docker 与公网部署没有在这里验收。
