# SMDAF Agent Bridge

状态：suspended

当前 Android 应用没有 Agent Gateway、监听端口或 Token。这里的 stdio 脚本和
`config.example.json` 只保留休眠设计，不能用于当前版本接入。

## 休眠代码测试

`src/smdaf_mcp_stdio.py` 是 stdio 入口，`tests/` 保存协议回归测试。仅使用 Python 标准库。

在仓库根执行，测试使用本地 HTTP 替身：

```powershell
python -m unittest discover -s integrations/agent-bridge/tests -p 'test_*.py' -v
```

恢复 Agent 前必须遵循根 README 和 [ADR-0007](../../docs/adr/0007-suspend-and-isolate-agent.md) 的隔离门禁。
