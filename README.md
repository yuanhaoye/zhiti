# 智体

> 一张角色卡，一个有人设、有记忆、有好感与信任的"她"；你可以和她聊天、按章节演一部戏，或听她讲故事。

一个 **Android 上的纯文字角色扮演 App**：没有工具调用、不操作手机、不联网检索，只用文字和你相处。

- 包名 `com.zhiti.roleplay`
- 当前版本 `1.0.14`
- 许可 [Apache-2.0](LICENSE)（内置背景音乐的授权**不在此范围内**，见 [NOTICE](NOTICE)）
- 这是一个**个人项目**，非官方、非商业：不内置任何 API Key，模型服务由你自己提供

---

## 它能做什么

**四种模式**

| 模式 | 谁在主导 | 你是什么 |
|---|---|---|
| 普通 | 你 | 自由聊天；你也可以给自己设一个角色（名字 / 身份 / 设定） |
| 剧情 | 编剧 AI 出分章大纲，你走主线 | 主角；顶部有章节与目标，走到岔口时她给 2–3 个选项 |
| 故事 | 她 | 配角，被她的叙事拉着走（说书人视角） |
| 无角色 | 模型本身 | 不套卡、不注入任何设定 |

**角色与关系**

- 角色卡：名字、品种、外貌、性格、说话风格、字数、禁忌、自定义设定、立绘图集、头像裁切
- 一局一个世界：世界观、初始场景、硬规矩（确认后定死）
- 好感 / 信任（0–100）+ 最多三个自定义数值，每个区间会翻译成"她现在怎么待人"
- 记忆：每 8 条消息云端蒸馏一次（摘要 + 事实 + 进度 + 数值）；事实分三层（长期 / 这一局 / 此刻）注入，旧事实可被覆盖或作废
- 副角色：按用户回合保留，30 回合没提到就归档，可手动恢复或合并重名
- 副角色会自己开口：一轮回复里以「【名字】」开头的一段算那个配角说的，会单独成一条带名字的气泡；主演没让配角开口时，再用一次小请求判断"这句该谁接"（不接就什么也不加）
- 长按副角色可「设为常驻 · 永不归档」，常驻的会排在提示词最前面，不会被自动归档挤掉

**躯壳**

- 富文本：markdown、代码块、```` ```html ```` 在沙箱 WebView 里真实运行
- 离线语音朗读（sherpa-onnx，**需自行放入运行时**，见下）
- 八首内置背景音乐，按剧情基调自动切换
- 深浅色跟随系统；提示词后台可在 App 内直接改
- token 账本（今日 / 累计 / 上一次）

---

## 快速开始

### 构建

需要 **JDK 17**、**Android SDK 34**（含 `build-tools/34.0.0`）。没有 Gradle，用 `build.ps1` 直接走 `aapt2 → javac → d8 → zipalign → apksigner`。

```powershell
$env:ANDROID_SDK_ROOT = "C:\path\to\android-sdk"
$env:JAVA_HOME        = "C:\path\to\jdk-17"

powershell -ExecutionPolicy Bypass -File .\android\build.ps1
# 产物：build\zhiti-debug.apk
```

### 安装

```bash
adb install -r build/zhiti-debug.apk
adb shell am start -n com.zhiti.roleplay/.MainActivity
```

### 首次启动

App **不内置 API Key**。第一次打开会让你选一条路：

1. **登录 DeepSeek 账号**（按量计费）——可选，非官方集成，见 [PRIVACY](PRIVACY.md)
2. **自备 API（BYOK）**：设置 → 对话由谁回答 → 自定义 API，填接口地址、Key、模型名（任何 OpenAI 兼容接口）

不配置也能浏览界面，发消息前会提示先去设置。

---

## 语音朗读（可选）

为了让仓库保持在可克隆的大小，**本项目不再内置 17 MB 的语音运行时**。TTS 的入口、导入与朗读逻辑都在代码里，缺的只是两个原生库：

```
android/app/src/main/jniLibs/arm64-v8a/
  libsherpa-onnx-jni.so     # sherpa-onnx 的 JNI 运行时
  libc++_shared.so          # LLVM 运行时
```

把这两个文件放进去重新构建，即可获得带语音的安装包；语音模型（`model.onnx` / `lexicon.txt` / `tokens.txt`）仍然在 App 内「设置 → 语音朗读 → 导入语音模型」导入，不随包分发。

没有原生库时，设置页会显示"这个安装包没有内置语音运行时"，不会崩溃。

---

## 目录

```
android/app/src/main/
  java/com/zhiti/roleplay/      50+ 个 Java 文件，全部逻辑
  res/                          资源
  assets/bgm/                   八首内置背景音乐（授权见 NOTICE）
  jniLibs/                      原生库目录（默认为空，见"语音朗读"）
android/build.ps1               构建脚本
docs/                           文档（见下）
```

关键文件：`ChatPanel`（对话与四种模式的 UI）、`ChatClient`（SSE 流式）、`MemoryLoop`（蒸馏与记忆注入）、`Story` / `Tale`（剧情与故事的导演注入）、`Store`（对话持久化）、`PromptStore`（提示词后台）。

## 文档

- [创作手记](docs/创作手记.md) —— 这个项目怎么来的、许愿式开发的过程与代价
- [对外短文](docs/对外短文.md) —— 给第一次听说它的人
- [开发笔记](docs/DEVELOPMENT_NOTES.md) —— 架构与踩坑
- [创作手记（详版）](docs/创作手记-详版.md) —— 更长的开发过程记录

---

## 已知限制

- **没有 Gradle 工程**：构建依赖 `build.ps1`（Windows + PowerShell）
- **账号登录沿用 DeepSeek Harness 桌面客户端的鉴权方式**（自定义请求头，见 `Account.java`）；官方若调整接口，这一块会失效
- **debug 签名**：不是发布签名，不能直接上架
- **账号 token 存在应用私有 SharedPreferences**（明文），正式发布前应改为 Android Keystore
- **记忆是摘要式的**：单局 30–60 轮体感稳定，100 条消息以上细节会淡
- **语音需要自行补原生库**（见上）
- 数据只在本机：卸载即清空，无云同步、无备份服务

## 贡献

见 [CONTRIBUTING.md](CONTRIBUTING.md)。提 issue 前请先看「已知限制」。

## 许可

- 代码：[Apache License 2.0](LICENSE)
- 内置背景音乐：**不随本仓库的 Apache-2.0 授权**，仅供个人非商业试听，详见 [NOTICE](NOTICE) 与 [assets/bgm/README.md](android/app/src/main/assets/bgm/README.md)
- 第三方组件与商标说明见 [NOTICE](NOTICE)
