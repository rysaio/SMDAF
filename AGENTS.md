# AGENTS.md
>coding agents guidance in SMDAF

## 代码部分
只在修改内部代码用
1. **先读指引文档**：开始任何代码排查或修改前，先读取根目录 `CODEBASE_MAP.md`，根据 `ENTRIES` 与 `FLOWS` 路由定位目标模块；命中 `[map]` 时继续读取对应子部分 `<dir>/CODEBASE_MAP.md`。
2. **仅列目标目录**：明确模块/包路径后，再对该具体目录执行有依据的限定域查找。
3. **读代码**：先看（若有）开头总说明，再读具体代码。
4. **严禁全仓盲扫**：禁止一上来对仓库做递归文件枚举（如 `Get-ChildItem -Recurse`、`find`、`tree`）或无路径限定的全仓搜索，避免把 `build/`、`.gradle/` 和无关目录文件名灌进上下文。

## 外围文件
- github发布构建相关文件- `.github/` 
- release相关- `scripts/release/` `scripts/README.md`
