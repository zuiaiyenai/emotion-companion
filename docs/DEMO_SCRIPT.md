# 五分钟演示

|时间|操作|讲解及源码|
|---|---|---|
|0:00–0:45|打开页面并注册演示账号|Java 是业务入口；AuthController 与 SecurityConfiguration 处理认证和 CSRF|
|0:45–1:40|输入「明天答辩，我很紧张」|workflow.py 的 assess 分支让用户倾诉|
|1:40–2:35|追问「上台前一分钟能做点什么」|先开启 RAG；knowledge.py 查询真实 pgvector，只展示实际采用的卡|
|2:35–3:20|保存一条偏好，新建会话询问偏好，再停用|ChatStore 按用户读取 enabledMemories|
|3:20–4:10|刷新、改名、查看历史|ChatController、ChatMapper.xml 与 Vue 接口对应；完整写入后 SSE 才发 done|
|4:10–5:00|打开 CI 与检索报告|解释 Recall@3、盲测误召回和人工质量审核边界；如使用模拟模式，开场即说明|
