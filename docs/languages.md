# 多语言管理

## 日语 26 键

在「键盘 → 输入方案 → 多语言管理」下载日本語。需要约 92 MiB 流量，安装和输入法缓存合计建议预留 240 MiB。下载中断后再次点击会复用已通过校验的文件。也可以使用本地文件选择器导入当前版本对应的 `ja-JP.xalang`。

安装后重启小爱输入法，在键盘选择中点「日本語」。原有英文模式继续使用宿主英文输入，切回中文模式可使用已选的日语引擎。要恢复中文，在键盘选择中选回拼音或其他方案。禁用或删除语言包后重启输入法以结束已有会话。

| 输入 | 用法 |
| --- | --- |
| `nihongo` | 点选日本語、にほんご或ニホンゴ |
| `gakkou` | 双写辅音表示促音，首选学校 |
| `kan'i` | 在元音前用撇号明确区分ん和后面的假名 |
| `ko-hi-` | 用连字符输入长音符 |
| `kyouhatenkigaiidesune` | 整句转换为今日は天気がいいですね |

空格上屏首选，退格按原始按键撤销。一次最多组合 64 个按键，继续输入会确认上一组首选。当前只支持整组确认，尚无分段改选、个人学习或假名滑行布局。

## 数据和扩展

- [Mozc 开源词典和连接代价表](https://github.com/google/mozc/tree/83e3c2bc7dd937cdfaeefc12dffce68a1e4a58bb/src/data/dictionary_oss)固定到同一修订。许可说明位于「词典与许可」和 [mozc-notices.txt](../app/src/main/assets/languages/mozc-notices.txt)。转换器为本项目的 Kotlin 实现，按词条代价和相邻词性连接代价搜索整句候选。
- `LanguageCatalog` 注册受支持的包、文件摘要、下载地址、编译器和会话工厂。`KeyboardChoice` 提供持久 ID 和语言标签。新方案实现 `CompositionEngine`，按需声明额外按键。引擎代码随模块发布，外部文件只包含数据。更新词典时需要同步变更源文件摘要和成品摘要。
- `LanguagePack` 校验源文件和安装包，校验通过后原子替换。`LanguageRuntime` 通过受限 Provider 将数据复制到输入法私有目录。每个会话独立保存按键和搜索状态，共享只读映射。未就绪时保留原生拼音。输入文本不发往下载源。
- 日语包 v1 使用大端整数。文件依次为魔数 `0x584A4101`、2672 × 2672 个 16 位连接代价、2²⁰ 个 32 位词条链头偏移、变长词条。词条包含前一偏移、左右词性和代价、读音与词面字节长度、两段 UTF-8 数据。偏移均相对文件开头，0 表示链尾。

## 复现语言包

在项目根目录用 PowerShell 运行以下命令。需要能够访问 GitHub，或在 `work/ja` 放置上述修订的 `connection_single_column.txt` 和 `dictionary00.txt` 至 `dictionary09.txt` 后省略环境变量。

```powershell
$env:XATYPE_DOWNLOAD_JA = '1'
try {
    .\gradlew.bat testDebugUnitTest --tests '*JapanesePackTest' --rerun-tasks
} finally {
    Remove-Item Env:XATYPE_DOWNLOAD_JA
}
```

测试会检查全部源文件、成品摘要、候选和整句输入，输出 `work/ja/ja-JP.xalang`。缺少本地数据且未要求联网时跳过这项集成测试。常规罗马字、候选、宿主桥接和导入异常测试不依赖网络。
