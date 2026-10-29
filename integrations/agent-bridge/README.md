# SMDAF Agent Bridge

状态：suspended

当前 Android 应用没有 Agent Gateway、监听端口或 Token。这里的 stdio 脚本和
`config.example.json` 只保留休眠设计，不能用于当前版本接入。

## 休眠代码测试

测试使用本地 HTTP 替身，不需要 Android 设备，也不能证明当前应用存在 Agent 能力：

```powershell
python -m unittest -v test_smdaf_mcp_stdio.py
```

恢复 Agent 前必须遵循根 README 和 ADR-0007 的隔离门禁。
