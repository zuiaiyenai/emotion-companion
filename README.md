# 伴语 V2.0 · Java + AI 陪伴应用

**核心工程完成版，真实 AI 质量验收待完成。** 面向希望自主控制记忆、交流偏好和回访时间的用户。建议先看 [7 分钟演示](docs/v20-final/DEMO_SCRIPT.md) 和 [Windows 启动说明](docs/v20-final/DEPLOYMENT.md)。

## 可演示的功能

- 创建伙伴，设置语气与陪伴方式，编辑、应用或暂停风格卡。
- 聊天、刷新历史、断线后恢复草稿，同一消息编号防重复写入。
- 经确认保存个人记忆，跨会话读取、停用和删除。
- 识别约定意图，用户确认后持久化，支持取消、静默时段与到期回访。
- 注销时校验密码及二次确认，清理关联业务记录与登录会话。

## 试试两种对话

下面是两组演示输入。可以用它们观察意图判断和知识检索如何影响回复。

| 输入示例 | 观察重点 |
| --- | --- |
| 「今天面试没过，有点难受，只想找人说说。」 | 回复是否先回应感受，尊重用户只想倾诉的意愿？ |
| 「面试前总是很紧张，有没有一个现在就能做的放松练习？」 | 启用检索后，能否结合知识卡给出具体步骤？ |

**本地体验**　默认模拟模型可用于检查注册、会话和消息收发。评估回答质量时，请记录实际模型和检索配置。

**数据边界**　尝试外部模型时建议使用虚构对话。可以先查阅[知识卡来源与许可](agent/knowledge/NOTICE.md)，并核对模型配置和数据发送范围。

## 工程链路

Vue 3 + TypeScript → Spring Boot 4 / Java 21 → FastAPI / LangGraph。Java 持有认证、事务和调度，Python 负责意图、检索和回复。PostgreSQL 16 + pgvector 保存业务数据与公开知识，Redis 保存 Session 和短期状态。浏览器以 POST 接收 SSE，Java 与 Agent 通过 HTTP/NDJSON 交互。

聊天采用短事务和数据库唯一约束，回访采用带到期时间的租约并在提交前重新验证。上游失联时限制读流，先校验回复再展示。详见[真实调用链](docs/v20-final/ARCHITECTURE.md)、[数据设计](docs/v20-final/DATABASE_DESIGN.md)、[恢复验证](docs/v20-final/CROSS_SERVICE_RECOVERY.md)。

## 快速演示与测试

本机准备好 JDK、Python 虚拟环境、独立数据库二进制以及 Java 和 Web 构建产物后，在仓库根目录运行以下命令。地址为启动终端打印的 http://127.0.0.1 加 Web 动态端口。回车停止。

```powershell
.\.venv\Scripts\python.exe docs/v20-final/demo_windows.py
```

用 --check 自动启动并自检。单元与集成测试命令见[测试报告](docs/v20-final/FINAL_TEST_REPORT.md)。[排障手册](docs/v20-final/TROUBLESHOOTING.md) · [面试题](docs/v20-final/INTERVIEW_GUIDE.md)

本分支为公开演示版。Mock 仅验证工程链路，真实 AI 风格历史未达标。独立评审材料、内部交接和费用记录不随代码发布。
