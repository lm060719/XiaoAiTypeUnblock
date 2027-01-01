# XiaoAiTypeUnblock（超级小爱输入法净化）

基于 **libxposed (API 102)** 的 Xposed 模块，仅保留超级小爱输入法的**净化 / 机型解锁**功能，原仓库中的键盘、外观、词库、剪贴板、手写、符号面板、主题商店、诊断与在线词库等功能及其源码均已移除。

## 保留的功能

### 内容与隐私净化
- **解除 AI 表达拦截**：放行 AI 响应中的 `safety_blocked` 等表达拦截判定。
- **解除语音转写审查**：抑制语音转写/ASR 错误码 30002 对应的内容审查提示与回调。
- **拦截云端黑名单下发**：阻断云端黑名单附件/规则的下发。
- **拦截小米遥测与埋点**：拦截宿主进程向小米上报的遥测与埋点数据。

### 系统与机型解锁
- **解除澎湃 OS 4+ 限制**：绕过系统属性与版本校验，在低版本/第三方 ROM 上正常使用 AI 服务。
- **解除 AI 功能机型限制**：放开端侧 AI 能力的机型与服务校验。

各开关默认关闭，在模块设置页逐项开启；设置通过桥接 Provider 下发到被 Hook 的宿主进程。

宿主进程每个进程只读一次设置，**改完开关需要重启输入法进程（或重启手机）才生效**。

## 作用范围

- `com.xiaomi.type`（超级小爱输入法）

六个净化 Hook 全部安装在输入法进程内，其余系统应用不注入：`com.miui.phrase` 与 `com.android.systemui` 只服务于原仓库的剪贴板、外观等功能，随这些功能一并移除。

## 源码结构

```
app/src/main/java/io/mo/xatype/
├── XiaoAiTypeModule.kt      # 模块入口，装载下列六项 Hook
├── hooks/                   # 六项净化 Hook
├── compat/                  # 宿主符号 / 指纹匹配基础设施
├── config/                  # 净化开关配置（由设置页经 Provider 下发）
├── provider/                # 设置桥接 Provider 与调用方校验
├── util/                    # Hook 生命周期与日志工具
└── ui/                      # 净化设置单页
```

## 构建

由仓库根目录的 Gradle Wrapper 构建：

```bash
./gradlew :app:assembleRelease
```

签名相关环境变量沿用原仓库的 Actions 配置（`ANDROID_KEYSTORE_PATH` 等）。
