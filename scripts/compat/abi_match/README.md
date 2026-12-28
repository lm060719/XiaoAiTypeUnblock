# 键盘 DEX 指纹离线回放

在项目根目录使用 Python 3.11 或更新版本。生成索引需要 `androguard==4.1.3`。从同一个宿主 APK 解出所有 `classes*.dex`，按顺序传给 `index_dex.py`。只读取自己生成的可信 pickle 文件。

以下示例使用 21788 的两个 DEX。

```powershell
$tools = 'scripts/compat/abi_match'
$aliases = 'scripts/compat/keyboard-abi-aliases-21788.json'
$resource = 'app/src/main/resources/xatype/keyboard-abi-21788.json'
python "$tools/index_dex.py" work/host.pkl work/classes.dex work/classes2.dex
python "$tools/verify.py" work/host.pkl $resource $aliases
```

校验器先回放原始索引，再改写默认包类名和引用，保留原指纹。两轮都检查锚点唯一性、目标描述符、方法签名、字段类型和声明类。使用新样本时，需要独立核对该样本的目标映射。

修改映射后，可生成候选资源，回放通过后再替换正式文件。

```powershell
python "$tools/generate.py" work/host.pkl $aliases work/candidate.json
python "$tools/verify.py" work/host.pkl work/candidate.json $aliases
```

| 宿主构建 | 本次离线核对范围 |
| --- | --- |
| 20701 | 旧版外观、材质和 Compose 状态，73 条规则 |
| 21053、21246 | 键帽和符号栏，各 11 条补充规则 |
| 21358、21448、21571 | 键帽、符号栏和手写候选，各 13 条补充规则 |
| 21363 | 复用 21358 的补充指纹，符号栏类从 `fa.ta` 变为 `fa.ua` |
| 21788 | 12 个分组，253 条规则和 180 个锚点 |

旧版外观使用 `keyboard-abi-aliases-20701.json`。补充规则的映射和资源均名为 `keyboard-bindings-构建号.json`，分别放在 `scripts/compat` 和 `app/src/main/resources/xatype` 下。

离线回放不能验证 ART、DexKit 原生库或 Hook 安装。连接有授权的 Android 设备后，用 `scripts/verify-host-fingerprints.ps1` 验证真实扫描，再在输入法中复测对应功能。
