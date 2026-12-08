# 故障恢复验证

- 客户端收到未以 done 结束的 SSE 时报告中断。按字节分片的中文和断流由 web/tests/stream.test.ts 覆盖。
- 分类服务超时时走固定支持。知识检索超时时无引用回退。Python 测试检查普通生成不会在分类故障后执行。
- Java 的定时任务标记过期 generating，完成事务拒绝过期写入。已持久化的轮次通过 /turns/{turn} 查询。
- scripts/ci_faults.py 在专属 CI 中模拟助手写库失败，要求没有 done、没有助手行且轮次 failed；还覆盖 Agent 停止及恢复。
- scripts/ci-recovery.sh 验证 Redis、PostgreSQL 暂停时 readiness 返回 503，恢复后返回成功。用 pg_dump/pg_restore 在新的测试库比对消息行数和 20 张知识卡。上述动态故障项以最终 CI 步骤结论为准。
