# 工程参考

心语 README 描述 React/FastAPI、长期记忆与 RAG。上游 LICENSE 为 MIT。阅读其 RAG 分块策略选择器后，伴语采用人工编写的短卡作为可引用单元，首版无需通用文档切块。[心语](https://github.com/congde/emotional_chat)

Giftia 的 LICENSE 为 GNU Affero General Public License v3；其 emotion_graph 包含对话节点、记忆检索和流式工作流。本项目借鉴条件分支思想，独立实现 assess → retrieve/reply，不移植上游源码、提示词、角色资料或数据。[Giftia](https://github.com/wenbo-zhang1/giftia/blob/main/backend/emotion_graph.py)

本机售后系统提供 Java 负责写事务、Python 接收授权上下文的职责划分参考。项目中的回归问题均为合成文本。公共知识许可逐卡记录，改编说明见 [来源声明](../agent/knowledge/NOTICE.md)。

## 独立审计的来源核对

GitHub 的心语 LICENSE 元数据显示 MIT。Giftia 的 API 识别字段为 NOASSERTION，实际 LICENSE 正文标题为 GNU Affero General Public License Version 3。本仓以产品与编排思路为参考，发布清单中没有两个上游的源码包或模型权重。BGE 原模型条目标注 MIT，实际部署下载 ONNX 文件时另行核验固定摘要。Vue/Maven/Python 依赖按各自包元数据获取；本次源码交付不发布容器镜像或依赖二进制。[心语 LICENSE](https://github.com/congde/emotional_chat/blob/HEAD/LICENSE) · [Giftia LICENSE](https://github.com/wenbo-zhang1/giftia/blob/HEAD/LICENSE) · [BGE 模型卡](https://huggingface.co/BAAI/bge-small-zh-v1.5)

WHO 出版页的版权字段明确列示 CC BY-NC-SA 3.0 IGO。NIMH 自我照顾页面的转载说明允许注明来源后再用文字，图片另有限制。随库发布的 20 张卡有 5 张 WHO 指南改编、3 张依据 WHO 问答自行表述、12 张 NIMH 相关文字或自拟沟通示例。截图均为本项目界面的合成对话。代码仓库当前无统一的根许可证，卡片保留逐卡许可。[逐卡署名](../agent/knowledge/NOTICE.md)
