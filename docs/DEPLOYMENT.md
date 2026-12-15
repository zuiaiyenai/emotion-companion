# 本地开发与演示
## DeepSeek 本机聊天

本机演示和新开发配置默认使用 DeepSeek 官方 API，模型为 `deepseek-flash`。在 Agent 的私有运行环境中设置 `DEEPSEEK_API_KEY`。Windows 可运行以下 PowerShell 命令，通过隐藏输入保存到当前用户的环境变量。

```powershell
$key = Read-Host 'DeepSeek API Key' -AsSecureString
[Environment]::SetEnvironmentVariable('DEEPSEEK_API_KEY', [Net.NetworkCredential]::new('', $key).Password, 'User')
```

从能读取新变量的终端或 PyCharm 重新启动 Agent，刷新聊天页面。缺少凭据时页面提示配置密钥，聊天接口返回 503。只将密钥提供给服务端。历史 V1.2 的质量数字对应百炼，Mock 仅供显式选择的离线测试。[官方 API 文档](https://api-docs.deepseek.com/)


## V1.2 演示机

V1.2 验收时的 Windows 专属配置为前端 15185、Java 18085、Agent 18015、PostgreSQL 55449、Redis 56412。已有审计数据库 companion_audit_1209 包含 20 张知识卡。Vue 登录后显示实际 Agent 模式。隔离 Chromium 浏览器可以从本机地址验证演示。[打开伴语](http://127.0.0.1:15185/)

新检出按下文准备 Docker 数据层、IDEA 的 Companion Backend、PyCharm 的 Companion Agent 与前端。演示机使用项目专属原生数据服务，prepare-ide.ps1 将所选数据库及 Redis 端口写入忽略的本机配置。真实模式需要进程可用的北京百炼密钥。

12 月 9 日独立验收使用 Windows、JDK 21、Python 3.12、Vue、原生 PostgreSQL 16.9/pgvector 和专属 Redis。演示页为 http://127.0.0.1:15185 ，模式是 Mock + BGE。Java 在 18085、Agent 在 18015。此地址只在演示主机上有效。

## 新机器用 Docker 准备数据库

准备 Docker Desktop Linux 引擎、JDK 21、Maven、Python 3.12 和 Node 22.13 或以上的 LTS。以下命令从项目根目录运行。PowerShell 的 `mvn -version` 应显示 JDK 21，PyCharm 使用根目录 `.venv/Scripts/python.exe`。

~~~powershell
. ./scripts/setup.ps1
$env:POSTGRES_PORT='55432'
$env:REDIS_PORT='56379'
docker compose up -d --wait
py -3.12 -m venv .venv
./.venv/Scripts/python.exe -m pip install -r agent/requirements-test.txt -r agent/requirements-rag.txt
npm.cmd --prefix web ci
./scripts/prepare-ide.ps1 -BackendPort 8085 -AgentPort 8010 -WebPort 5173 -Rag
~~~

首次 setup 会生成四个项目凭据，保存在被 Git 忽略的 .env。prepare-ide 生成的端口和模式配置在 .artifacts/ide 中。Compose 默认端口受当前终端的环境变量影响，上述两项赋值用于固定本项目端口。已有数据库和密码须配套使用。

## IDEA、PyCharm 与 Vue

1. 在 IDEA 打开 backend/pom.xml，导入 Maven 工程并选择 JDK 21。运行 **Companion Backend**。配置指定仓库内 application.yml 和项目专用属性文件，并将管理端口与业务端口绑定在一起。首次启动会执行 Flyway 迁移。
2. 运行 `./scripts/seed-knowledge.ps1`。导入程序校验模型文件摘要，并使用写连接将 20 张卡及其 512 维向量写入所选数据库。
3. 在 PyCharm 打开 agent 目录，选择上述项目虚拟环境，运行或调试 **Companion Agent**。入口 dev.py 使用所选端口、提供方和知识库只读连接。
4. 在独立 PowerShell 执行 `./scripts/start-web.ps1`，浏览器访问 http://127.0.0.1:5173 。Vite 将同源 /api 请求代理到准备步骤选定的 Java 端口。

两项 IDE 配置已随源码交付。[IDEA 配置](../backend/.run/Companion%20Backend.run.xml) · [PyCharm 配置](../agent/.run/Companion%20Agent.run.xml)

## 本机百炼配置

在用户自己的 PyCharm 运行环境设置 DASHSCOPE_API_KEY，模型为北京区域 qwen-plus。若选择终端运行，可在同一终端使用受掩码输入，退出终端后该进程级配置失效。

~~~powershell
$credential = Read-Host '北京百炼 API Key' -AsSecureString
$env:DASHSCOPE_API_KEY = [Net.NetworkCredential]::new('', $credential).Password
Remove-Variable credential
./scripts/prepare-ide.ps1 -BackendPort 8085 -AgentPort 8010 -WebPort 5173 -Provider qwen -Rag
./.venv/Scripts/python.exe agent/dev.py
~~~

在 PyCharm 配置时，使用本机私有的环境变量设置，或从已配置环境启动 IDE。请勿把密钥保存到共享的 .run 文件。当前演示机检查了进程、用户、机器环境和项目 .env，均无本机百炼密钥。选择 qwen 且密钥缺失时 dev.py 终止。仓库 Secret 供手动 Actions 使用。

## 脚本启停与复验

- `./scripts/start-dev.ps1` 根据已准备的配置启动项目应用和 Compose 数据服务。已有专用数据服务时使用 `./scripts/start-dev.ps1 -UseExistingDataServices`。初次从没有 IDE 配置的检出启动时沿用 Java 8080、Agent 8010 和 Vue 5173。首次启用 RAG 请在业务迁移完成后导入知识。
- `./scripts/stop-dev.ps1` 核对 PID、可执行文件和创建时间，只停止该脚本记录的应用进程树。IDE 手工启动的应用由对应 IDE 的停止按钮管理。数据容器和卷独立管理。
- 全容器模式使用 `docker compose -f compose.yaml -f compose.app.yaml up -d --build --wait`。浏览器默认访问 5173，nginx 代理到项目网络内的 Java。CI 另用 5191 验证整栈冷启动。
- 工程测试使用 Maven verify、Python pytest、Vue lint/test/build 和真实 pgvector/Redis 的浏览器回归。Java 的真实库测试需 `COMPANION_IT=true`，只指向测试库。恢复和备份注入脚本限定 GitHub 托管的临时项目。
- 本机复验时 Docker CLI 已安装，Linux 引擎管道不可用，WSL 状态提示尚需安装。本机实际验收使用原生专用实例。IDE 配置的 Java 参数与 PyCharm 入口均已从本机运行并验证页面。IDEA 图形启动被 Windows 返回“操作已被用户取消”，IDE 内点击 Run 的动作保留为未验证。

~~~mermaid
flowchart LR
    UI[浏览器] --> WEB[Vue 开发服务器或 nginx]
    WEB --> J[Spring Boot]
    J --> P[(PostgreSQL)]
    J --> R[(Redis)]
    J --> A[FastAPI]
    A -->|只读查询| K[(同库 pgvector 知识卡)]
    A -->|qwen 模式| Q[百炼北京]
~~~

## 已迁移专属库的低权限运行方式

默认本地开发角色同时负责迁移，Compose 初始化用户具有数据库管理员权限。在更长时间运行的演示部署中，将迁移与在线业务分开。先用迁移账号启动一次并完成 Flyway，然后在同一 PowerShell 中设置 COMPANION_RUNTIME_USER、COMPANION_RUNTIME_PASSWORD 和 COMPANION_FLYWAY_ENABLED。用户名使用未被占用的专属角色名，密码用本机安全输入或随机生成。仅在确认属于本项目的数据库执行以下操作。

~~~powershell
$env:COMPANION_RUNTIME_USER='companion_web'
$env:COMPANION_RUNTIME_PASSWORD=[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')
$env:COMPANION_FLYWAY_ENABLED='false'
Get-Content -Raw infra/provision-runtime.sql | docker compose exec -T -e COMPANION_RUNTIME_PASSWORD postgres psql -X -U companion -d emotion_companion -v "runtime_user=$env:COMPANION_RUNTIME_USER"
if ($LASTEXITCODE) { throw '业务角色创建失败，请检查当前库和角色名称' }
docker compose -f compose.yaml -f compose.app.yaml up -d --no-deps backend
docker compose -f compose.yaml -f compose.app.yaml restart web
~~~

脚本在事务内创建一个新角色，遇到已存在的角色会回滚。请在部署凭据管理中保存这个新密码。Java 运行时只取得该角色的业务表权限，读卡仍由 Python 的独立账号完成。后续数据库升级使用迁移身份单独执行。CI 在临时库验证业务请求，并检查活动连接的角色、数据库管理权限和知识卡写权限。[角色脚本](../infra/provision-runtime.sql)

## V1.1 本机联调

V1.1 验收时使用独立端口。前端为 http://127.0.0.1:15195，Java 为 18185，Agent 为 18115。Agent 使用 Mock 和本地 BGE/pgvector。百炼启用步骤见上文；本机进程、用户、机器及项目环境均缺少 DASHSCOPE_API_KEY，LOCAL_REAL_MODEL 为 BLOCKED。
