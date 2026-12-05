# 智体 · 开发笔记（公开体验版 1.0.0）

> 这份笔记把几代交接手册压缩成一份可读的开发史：它从哪来、现在怎么运转、哪些坑已经踩过、公开版砍了什么。
> 读者：接手的开发者，或想了解这个项目为什么这样写的人。

## 一、来历

智体最早从 harness mini（一个本地 AI 运行时项目）分出来。最早的目标只是“在手机上和一个角色聊天”，后来逐渐变成“AI 带你演”：

- **rp.17**：角色卡、世界观、记忆、数值、主动开口、富文本、本地模型、聊天背景。
- **rp.22–rp.28**：剧情模式；按剧本新建主演/配角；头像裁切；八首 BGM 进包；本地模式收进暗门。
- **rp.29–rp.35**：立绘查看/缩放、角色卡海报化、本地 TTS、气泡三键、世界观定死。
- **rp.36–rp.50**：故事模式；多气泡连发；旁白/台词分色；五幕；弹性节奏与 `[[换拍]]`。
- **rp.51–rp.68**：空卡与新对话收口、剧情卡归档、提示词后台、富内容容器、调试桥。
- **rp.69–rp.109**：记忆召回、四模式定型、一卡一模式一局、生图/导入、暮色剧场 UI、关系锁定、公开版准备。

私有开发版的包名一直没变，覆盖安装，用户数据没有断过。**公开版是另一个包 `com.zhiti.roleplay`，数据不互通。**

## 二、产品形态

四条产品线，同一个 App：

| 模式 | 谁主导 | 形态 |
|---|---|---|
| 普通 | 你 | 自由聊天，一张卡一个普通局 |
| 剧情 | 编剧 AI + 你 | 先出大纲、按大纲建卡，按章节演 |
| 故事 | 她 | 她搭舞台，你扮一个角色，她推着剧情走 |
| 无角色 | 模型自己 | 不套卡、不注入 system |

一卡一模式只能有一局；不同模式各有一局。判断用 `Store.hasInMode(cardId, kind)`，`kind` 为空是普通，`story` 是剧情，`tale` 是故事。

## 三、架构

### 入口与框架

- `MainActivity`：一个 `Pager`（0=抽屉、1=剧场、2=设置）、底 tab、键盘收起、开屏白纸、生命周期。
- `Pager`：横向翻页容器，带 `onSettled` / `onSwipeStart`。
- `Theme`：颜色、圆角、dp、pressable、全屏 Dialog 主题、Switch/SeekBar tint。
- `Sheet`：底部弹层；内容超 55% 屏高变内部滚动，按钮永远可见。
- `Picker`：选项弹窗，支持限高和 `footer()` 尾部动作。
- `Logs`：滚动日志 `files/logs/harness.log`。

### 聊天与内容

- `ChatPanel`：剧场页全部，消息渲染、发送、流式、停止/重答、chips、抽屉、四模式分支。
- `ChatClient`：SSE 客户端，账号/自定义两路；`cancel()` + `requestToken` 防串台。
- `RichContent` / `RichView`：markdown、代码块、围栏 HTML；WebView 自算高度、超宽缩放。
- `Speaker` / `Tts`：按句排队、单线程、可打断、可手动念某条。
- `Proactive`：主动开口（心跳、护栏、模型自决 speak/wait）。

### 角色卡

- `CharacterCard`：名字、品种、性别、特长、爱好、外貌、性格、风格、字数、称呼、禁忌、`extra` 自定义设定、头像裁切参数、`proactive`、`origin`、`relationship/affinity/trust`、`relationshipLocked`。
- `CharacterStore`：增删改查、剧情卡归档、空卡跳过（**不再在读取时删盘**）。
- `CharacterShop`：工坊列表，我的角色/剧情角色分组。
- `CharacterEditor`：详情与编辑，海报、头像裁切、自定义设定、关系段。
- `CardForge` / `CardPrompt`：一段话生成卡；把卡拼成 system 角色段。

### 世界、数值、记忆

- `Lore` / `LorePanel` / `LoreForge`：世界观、初始场景、硬规则、冻结。
- `Stats`：好感/信任/自定义数值，翻译成行为描述，关系阶段。
- `Memory` / `MemoryLoop`：每 8 条消息云端蒸馏；失败不推进游标。
- `MemoryPrompt`：把“她记着的”拼成一段，挂到最新一条 user。
- `MemoryAxis` / `FactAxis` / `Segments`：召回底座。

### 剧情 / 故事

- `Story` / `StoryWizard`：剧情模式；`block()` 是导演注入。
- `Tale` / `TaleWizard`：故事模式；`block()` 是舞台注入，含节奏 `[[换拍]]` 与主线锚点。
- `TaleWizard.buildLoose()`：编剧 JSON 解析失败时的正则兜底。
- 两种模式都只走云端（账号或自定义）。

### 语音 / 音乐

- `Tts`：sherpa-onnx 离线 TTS，模型放 `files/tts/{model.onnx, lexicon.txt, tokens.txt}`。
- `Bgm`：内置八首 + 用户自备 + 静音 + 剧情按基调切换。

### 基础设施

- `Store`：对话存储 `files/store/chats.json`、事实表、草稿、多局查询。
- `App`：prefs、目录、启动。
- `Tokens` / `TokenMeter`：粗略 token 估算与用量账本。
- `PromptStore` / `PromptPanel`：提示词后台。
- `Account` / `AccountDialog`：DeepSeek 账号登录。
- `ApiPanel` / `ApiProfile`：自定义接口与历史配置。

公开版删除后共 **51 个 Java 文件**（1.0.13 起加了 `SideTalk` 判断器）。

## 四、数据

```text
files/
  characters/<cardId>.json
  covers/<cardId>.*
  store/chats.json
  store/chats.json.prev
  stats/<conversationId>.json
  lore/<conversationId>.json
  story/<conversationId>.json
  tale/<conversationId>.json
  prompt/prompts.json
  tts/
  bgm/
  bgm_pack_v2/
  logs/harness.log
```

prefs 关键键：`backend_mode`、`custom_base`、`custom_key`、`custom_model`、`account_model`、`chat_bg`、`chat_bg_alpha`、`bubble_style`、`theme`、`proactive_on`、`tab`、`relationship_locked`（卡内）、`public_onboarded`（公开版首启）。

## 五、核心机制

### system 怎么拼

```text
CardPrompt.of(card)
→ Lore.block()
→ Stats.block()
→ MemoryLoop.block()
→ 按模式追加 Story.block() / Tale.block()
→ extra_* 附加提示词
```

无角色模式 system 为空。**只放不变内容**；记忆、数值变化放最新 user 的附加段，避免破坏前缀缓存。

### 记忆

- 每 8 条消息蒸馏一次：摘要 + 事实 + 此刻 + 数值。
- 解析失败不推进游标。
- 召回结果挂到最新一条 user，不进静态 system。

### 剧情

- 编剧先出题材 → 三个方向 → 4–6 章大纲，每章 2–3 个节拍 + 一个只有导演知道的转折。
- 按大纲新建主演/配角，不复用已有卡；卡上记 `origin="story"`、`storyId`、`storyTitle`。
- `story.advance()` **只在用户点“推进一段”的专用请求完成后调用**，普通回复不推进。
- 导演约束：大纲 > 世界观 > 角色卡；跑题用台词拉回；每 3–5 轮才主动推进；不剧透。

### 故事

- 五幕：立人 / 起疑 / 逼到墙角 / 翻底 / 收场；每幕 3–4 拍。
- 一轮回复可连发 2–3 条，用单独一行 `---` 分隔，客户端拆成独立消息。
- 旁白/台词分色：`「」『』“”‘’` 里是台词，外面是旁白。
- 换拍权给她，但客户端兜底：不满 2 轮不许换，满 6 轮强推，目标达成且 ≥2 轮才 `[[换拍]]`。
- 叙事主权归 AI：用户不能改世界；只能决定“我在这个故事里做什么”。

### 语音 / 音乐

- TTS 按句合成，边生成边念，可打断。
- BGM 首播要解包到 `files/bgm_pack_v2/`，`aapt` 会压 mp3，不能直接 `openFd()`。
- 朗读时 BGM 音量压低。

### 账号 / BYOK

- 账号：DeepSeek OAuth / 余额 / `deepseek-flash`，请求时用一个自定义鉴权头（见 `Account.java`）。
- 自定义：OpenAI 兼容接口，base URL + API Key + model；火山方舟/ModelScope 有思考开关特判。
- 首次启动没有配置时给欢迎页：登录账号 / 去设置填自备 API / 稍后。

## 六、重要决策

| 决策 | 原因 |
|---|---|
| 一卡一模式一局 | 剧情/故事每局自带世界，跨局复用会串味 |
| 记忆按对话走 | 一局一个世界，换局不串味 |
| 故事大纲藏起来 | 显示“第几拍”会让用户按按钮推进，而不是听故事 |
| 旁白/台词分色不拆气泡 | 拆气泡像书，但会把一条回复切碎 |
| 换拍权给 AI，客户端兜底 | 全自动赶场，全人工变按钮器 |
| 本地模式收起，不删（私有版） | 4B 本地模型撑不起导演和长篇；公开版直接删 |
| 调试桥只监听 127.0.0.1 | 只在 debug 构建里起，靠 adb forward |
| 公开版保留账号登录 | 用户明确要求；README 里披露“可选第三方，非官方” |

## 七、踩过的坑

1. `ChatClient.cancel()` 不回调，`send()` 又会复位 `cancelled`；必须用 `requestToken` 守卫迟到回调。
2. SSE `onDelta` 是累计全文，不是增量；流式气泡和落盘气泡要用同一套底板，否则收尾会闪色。
3. `App.baseDir()` 是 `files/store`，不是 `files`；TTS/立绘目录容易接错。
4. `new OfflineTts(assets, cfg)` 配绝对路径会 SIGABRT，必须 `new OfflineTts(null, cfg)`。
5. `aapt` 会压 assets 里的 mp3，`openFd()` 抛异常；要解包到 `files/` 再播，换曲要换目录名。
6. 弹窗是独立 window，`getWindow().getDecorView()` 看不到；私有版的 `UiProbe` 就是为此存在，公开版已删。
7. Sheet 内容超 55% 屏高会变内部滚动，否则按钮被顶出屏幕。
8. 横向控件在 Pager 页面里要在页面层 `onInterceptTouchEvent(ACTION_DOWN)` 抢手势。
9. 改值刷新不要 `dismiss()+open()`，滚动会回顶；原地 setText。
10. 底 tab 键盘弹起会顶到键盘上方；用 `getWindowVisibleDisplayFrame` 高度差判断，`updateNav()` 做唯一入口。
11. 改设备 JSON 必须 pull → Python 改并校验 → push → `run-as cp`；不要 PowerShell 重定向。
12. 旧卡关系/好感/信任已锁定；新卡只允许初设改一次；`relationshipLocked` 老卡默认 true。
13. 主题切换要保留当前对话；`uiMode` 在 `configChanges` 里，必须自己存/恢复 `chat_id`。
14. Switch/SeekBar 默认蓝色会破坏暮色剧场配色；统一走 `Theme.tintSwitch/tintSeekBar`。
15. 气泡底色嵌套 Sheet 要防重复叠层；`ChatLook` 用静态 `current` 先 dismiss 旧层。

## 八、公开版做了什么

### 删除

- 本地模型：`LocalModel`、`LocalModelPanel`、`LocalModelService`、`LocalRuntime`、`ModelScanner`、`ModelPickDialog`。
- 调试桥：`TestBridge`、`UiProbe` 及其调用点。
- `libllamaserver.so`、`cacert.pem`。
- 本地服务权限、`MANAGE_EXTERNAL_STORAGE`、前台服务/通知权限。
- 内部包名、`dsh` APK 名、设备序列号、构建脚本里的本机路径。
- 下载目录自动导入 TTS 模型（改回 SAF 文件夹选择）。

### 保留

- DeepSeek 账号登录、`Account`、`AccountDialog`、`api.deepseek.com`、`deepseek-flash`。
- 自定义 API / BYOK。
- 四模式、角色卡、世界观、记忆、数值、RichView、TTS、8 首 BGM。
- `Awake` + `WAKE_LOCK`（账号/自定义长请求保活）。

### 改动

- 包名 `com.zhiti.roleplay`，App 名“智体”，versionCode 1 / 1.0.0。
- Manifest 只留 INTERNET、WAKE_LOCK；去掉 `debuggable`、`usesCleartextTraffic`、user CA。
- 首次启动欢迎页：登录账号 / 去设置填自备 API / 稍后。
- `SettingsPanel` 模型卡只保留账号/自定义；TTS 只保留 SAF 导入。
- `build.ps1` 用 `ANDROID_SDK_ROOT` / `JAVA_HOME`，产物 `zhiti-debug.apk`。
- 构建脚本、README、开发笔记进公开目录。

## 九、当前状态 / 待办

已完成：

- 公开版源码编译通过，APK 31.57 MB。
- APK 已导出到桌面：`智体-1.0.0.apk`。
- 51 个 Java 文件；包名/版本/权限/标签检查通过。
- APK 内无 `libllamaserver.so`、无 `cacert.pem`；BGM 8 首、sherpa 保留。

未完成 / 风险：

- **设备离线，公开 APK 还没真机安装验证**。需要在设备恢复后 `adb install -r` 跑一遍首启、登录、自定义接口、TTS、BGM。
- debug 签名，不是 release keystore。
- 账号 token 仍是私有 SharedPreferences 明文；上架前改 Android Keystore。
- 首次启动欢迎页只做引导，不做“测试连接”；BYOK 表单仍在设置里。
- 账号登录依赖一个自定义的鉴权请求头；如果 DeepSeek 侧调整接口，这块需要同步跟进。
- 内置 BGM 的再分发授权需确认。
- 没有 Gradle 工程；公开仓库构建仍是 `build.ps1`。
- 无 LICENSE；开源前补。

## 十、构建与验收

```powershell
$env:ANDROID_SDK_ROOT = "C:\Android\Sdk"
$env:JAVA_HOME = "C:\Java\jdk-17"
powershell -ExecutionPolicy Bypass -File .\android\build.ps1
adb install -r .\build\zhiti-debug.apk
adb shell am start -n com.zhiti.roleplay/.MainActivity
```

验收清单：

- [ ] 首启出现欢迎页，能进设置
- [ ] 登录 DeepSeek 账号 / 自定义 API 二选一
- [ ] 普通模式发一条消息
- [ ] 剧情模式建一局
- [ ] 故事模式建一局
- [ ] 角色卡编辑、关系锁定
- [ ] TTS 导入与朗读
- [ ] BGM 播放/静音
- [ ] 深色/浅色切换不丢当前对话

---

## 9. 1.0.13–1.0.14（2026-12-02）

### 1.0.13 · 副角色也会开口

- `Side.block()` 结尾改成允许配角出场：回复里可以单独一行以 `【名字】` 开头，其余是主角；主角说话不加任何前缀。
- 新增 `SideTalk` 判断器：主演回复之后，若有在场副角色，另发一次 80 token 的请求，只让它回答「这句该谁接」，输出 `名字｜台词` 或 `不接`。触发条件=用户那句很短、或沾到副角色名字、或距上次配角发言 ≥3 轮。
- `ChatPanel` 新增 `splitSideSpeakers()`（按名单切行、相邻同人合并、名单外不切）与名字标签；气泡上方 11sp 小字，头像用名字首字圆块。
- 侧栏长按成员可「设为常驻 · 永不归档」，常驻成员排在最前。

### 1.0.14 · 两个体验 bug

- **HTML 气泡被裁**：`RichView` 只在 `onPageFinished` 量一次高度，带图片/动画/字体的内容更晚才定高。改为 `onPageFinished` 后 350/1000/2400ms 各重量一次，取 `scrollHeight`、`body` 与 `documentElement` 的矩形高度，上限从 1.4 屏放到 3 屏，且高度只增不减。
- **打字中途断线**：`Pager` 只要横向位移超过 touchSlop 就回调 `onSwipeStart()` → `hideKeyboard()`，手指或光标稍微横着带一下就收键盘。改为 `onSwipeStart()` 不做事，只在 `onSettled(0)`（真的停在抽屉页）时收。
