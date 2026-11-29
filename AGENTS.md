# Repository Guidelines

## 项目概述

本项目是面向 Minecraft 26.2 / 26.3 的客户端 Fabric 模组，为 Hypixel SkyBlock 提供简体中文翻译。默认仅使用人工校对表；社区语料和兼容 OpenAI 的 AI 翻译需由用户选择启用。修改只能影响文本显示，必须保留游戏原有行为和文本交互，不能改变服务端数据。

当前使用说明见中文 `README.md`；`docs/upstream/` 是原模组的历史文档，不代表本分支的现有行为。

## 架构与数据流

- **初始化与触发分流**：`NPCTranslatorClient.onInitializeClient()` 作为纯组合根，按顺序加载路径/词典/配置/本地语料、启动 `HudScheduleTrigger` 与 `TtsService` 后台服务，并注册 `trigger/`（`HotkeyTrigger`、`ItemTooltipTrigger`、`ChatTrigger`、`LifecycleTrigger`、`CommandTrigger`、`SurfaceTrigger`）。18 个客户端 Mixin 保持最薄转发，仅调用对应 Trigger；Trigger 完成重入检查与参数/动作对象转换后下发给业务 `service/`。
- **细粒度业务域（`service/` + 各自 `domain/`）**：
  - `service/item/`：单物品提示框状态机与流水线（`ItemTooltipStateStore`、`ItemTooltipService`、`ItemTooltipKeys`、`ItemTooltipTranslator`、`ItemTooltipDecorator`、`ItemLinePlanner`）、第三方模组补译（`ModTooltipService`）、整页容器扫描与进度条（`PageScanService`、`PageProgressOverlay`）、属性碎片专译（`ShardTranslationService`）。
  - `service/chat/`：入站聊天分段保事件翻译（`ChatTranslationService`、`ChatMessageStore`、`ChatMessageReplacer`）、输入框反译（`ChatInputService`）、NPC 头顶气泡（`ChatBubbleService`、`ChatBubbleRenderer`）与语音播报（`TtsService`）。
  - `service/surface/`：HUD/Tab/Boss/世界标签零阻塞多表面翻译（`HudSurfaceService` 帧内只做 O(1) 查表与入队，由 `HudScheduleTrigger` 每 2 秒批量翻译）、成书（`BookTranslationService`）与悬停文本（`HoverTranslationService`）。
  - `service/translation/`：持久化词典与菜单回退（`DictionaryService`、`DictNamespace`）、显式 `TranslationContext`、Prompt 构建（`SystemPromptBuilder`）、AI 网关（`AiTranslationGateway`）与厂商协议策略（`provider/`）。
  - `service/lexicon/`：17 个纯本地规则、术语表、附魔提示与匹配器（`LocalRules`、`Glossary`、`PhraseBook`、`PhraseMatcher`、`TableNames`、`EnchantHints`、`HudText`、`RuntimeText`、`ScopedNames` 等）。
  - `service/telemetry/`：旁路原文与样本采集（`CollectorService`、`TooltipReadScope`）、覆盖率（`CoverageService`）、问题反馈（`ReportService`）与更新检查（`UpdateCheckService`）。
- **统一调度与全局异常**：`engine/TranslationEngine` 是基于有界 FIFO 任务队列的统一调度器，通过固定／自动并发和固定／线性退避策略消费 `Callable`。所有联网翻译从 `AiTranslationGateway.translateAsync()` 入队；更新检查和 TTS 下载不属于翻译任务。`ItemLinePlanner` 直接提交批次 Future，不得在消费者内阻塞等待子任务。业务错误通过 `exception/`（`TranslationException`、`ProviderErrorParser`、`GlobalExceptionHandler`）统一分类、限频聊天提示与构造提示框错误组件。
- **模板、持久化与来源控制**：`text/TranslationUtil` 将动态数字归一化为 `{0}`、`{1}` 等占位符；`DictionaryService` 将结果保存至 `config/npcTranslator/dict.json`（按 `PROVIDER@menu` 与共享空间回退）。`config/TranslationPolicy` 与 `TranslationSource` 严格控制纯本地模式不触发 AI 请求或复用禁用 AI 译文。
- **跨版本兼容**：两个 Minecraft 版本共用实现，通过反射回退和可选 Mixin 钩子兼容，不维护两套版本源码。

## 关键目录

| 路径 | 用途与修改注意事项 |
|---|---|
| `src/main26/java/com/npctranslator/NPCTranslatorClient.java` | 客户端组合根，仅做初始化装配与 Trigger 注册。 |
| `src/main26/java/com/npctranslator/mixin/` | 18 个客户端运行时 Mixin 拦截点；修改时保留目标方法描述符与跨版本兼容，逻辑转发至 `trigger/`。 |
| `src/main26/java/com/npctranslator/trigger/` | 事件/快捷键/命令/Mixin/定时触发器入口层（类 Spring Controller/Scheduled），负责参数转换并分发给 `service/`。 |
| `src/main26/java/com/npctranslator/service/` | 按业务域划分的细粒度服务层：`item/`、`chat/`、`surface/`、`translation/`、`lexicon/`、`telemetry/`，各子包含专属 `domain/` 模型。 |
| `src/main26/java/com/npctranslator/exception/` | 全局异常处理：`TranslationErrorType`、`TranslationException`、`ProviderErrorParser`、`GlobalExceptionHandler`。 |
| `src/main26/java/com/npctranslator/config/` | 分区配置（`section/`）、枚举（`enums/`）、来源与语言策略（`TranslationPolicy`）、旧版迁移、路径管理（`ModPaths`）与 YACL 界面。 |
| `src/main26/java/com/npctranslator/engine/`、`log/`、`text/`、`client/`、`gui/` | 非业务基础设施：统一调度引擎、SLF4J 日志门面、文本与格式工具、跨版本反射适配与通用 GUI 面板。 |
| `src/main26/resources/assets/hypixel-npc-and-items-translate/` | `defaults/` 存放翻译数据及本地静态规则（`local_rules.json`），`lang/` 存放模组界面本地化文本。 |
| `data/`、`tools/` | 校对工作簿、修正数据及生成脚本；遵守下文的数据再生成规则。 |
| `docs/` | 采集、发布流程与架构/业务学习图谱（`business-map.html`、`architecture-study.html`）。 |

`build.gradle` 仅选用 `src/main26/java` 和 `src/main26/resources`。`src/client/` 是未参与当前构建的 Fabric 示例代码，不要在其中实现功能。

## 开发命令

从仓库根目录执行，构建和运行工具版本见后文。

```powershell
# Windows PowerShell；cmd.exe 中可省略 .\ 前缀
.\gradlew.bat build "-PmcTarget=26.2"
.\gradlew.bat build "-PmcTarget=26.3"
```

POSIX 环境使用 `./gradlew`，参数相同。默认目标为 `26.3`。产物路径为 `build/libs/npc_translator_skyblock_zh-<mod_version>+mc<target>.jar`，不要安装 `-sources.jar`。

- **Windows 一键构建**：执行 `powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1` 或运行 `一键编译.bat`。脚本可能下载 Temurin 25 至 `jdk/`，读取系统代理，依次清理并构建两个目标，再将 jar 复制到仓库的上一级目录。
- **运行模组**：将对应版本的 jar 安装到 Fabric 客户端，并安装 Fabric API、YACL 和 ModMenu。原版 NPC & Items Translator 与本项目共用模组 ID，需先移除。使用 `Z` 或 `/translate` 打开设置。
- **测试与 lint**：`gradlew engineTest` 与 `gradlew configTest` 分别运行调度器及配置分组／规则加载回归（不依赖第三方测试框架），并由 `check`／`build` 调用。未配置 lint。开发客户端可用 `.\gradlew.bat runClient "-PmcTarget=26.2"`（或 `26.3`）启动；不使用游戏启动器的账号和配置。

数据维护使用 Python 3；工作簿导入、汇总依赖 `openpyxl`，缺少时可执行 `python -m pip install openpyxl`。

```text
python tools/import_terms.py data/SkyBlock术语表.xlsx
python tools/merge_collected.py <玩家TSV专用目录> -o data/收集汇总.xlsx
# 先填写汇总工作簿中的“校对译名”，再导入：
python tools/import_terms.py data/SkyBlock术语表.xlsx data/收集汇总.xlsx
python tools/export_skyblockzh.py <SkyBlockZH根目录> <已存在的输出目录>
```

务必显式传入工作簿，否则 `import_terms.py` 默认使用社区版。汇总脚本递归扫描 TSV，不要将仓库根目录作为输入，以免误读术语参考表。导出脚本会覆盖术语表、短语库，且不会创建输出目录。这些生成脚本会直接写入文件，没有试运行模式。

## 代码约定与常见模式

- **格式与命名**：沿用相邻 Java 代码风格，当前未配置格式化工具。类名使用 `PascalCase`，方法和字段使用 `camelCase`，常量使用 `UPPER_SNAKE_CASE`；Mixin 辅助方法常用 `npctranslator$` 前缀。可沿用中文注释和翻译元数据。
- **状态与依赖**：主要使用静态工具类和全局状态，包括 `ModConfig.INSTANCE`、并发缓存及持久化词典；未配置依赖注入容器。复用现有服务，遵守配置加载、重载边界。所有本地配置与数据文件路径统一收口在 `com.npctranslator.config.ModPaths`（统一收敛至 `config/npcTranslator/`），业务模块不得直接调用 `FabricLoader.getInstance().getConfigDir()`。
- **异步与错误处理**：联网翻译统一由 engine 的虚拟线程消费者执行；提交前捕获 `ThreadLocal` 菜单／聊天上下文，在消费者中安装并于 `finally` 清理。退避不得占槽位，取消执行中任务不能提前释放槽位。通过 `Minecraft.execute` 更新界面，异步处理前复制正在使用的提示行列表。保留原文的回退行为不等于吞掉调度错误。
- **格式不变量**：保留 `§` 格式码、私用区字符、图标、数字占位符、换行布局及点击/悬停事件。使用 `TranslationUtil.placeholdersMatch` 校验占位符集合；提示词、缓存键和文本还原必须使用一致的归一化逻辑。
- **规则作用域**：优先使用 `ScopedNames`、`RuntimeText`、`HudText` 等场景限定规则，不做全局单词替换。不得翻译真实玩家名，也不要修改其他模组底层的 Tab 数据。
- **兼容与匹配**：保留两个目标版本的反射回退和可选 `require = 0` Mixin。修改共用匹配语义时，同步检查 `PhraseMatcher` 与 `ShardPhraseMatcher`。
- **数据维护**：修改 `data/SkyBlock术语表.xlsx` 或持久化修正文件 `data/术语表修正.json` 后重新生成。不要手改生成文件 `table_names.json`、`table_lines.json`、`vanilla_names.json`。导入还会重写附魔数据并更新受保护名称，直接修改可能丢失；其他场景数据按各自格式维护，并非全部由同一个脚本生成。
- **换行与敏感信息**：按 `.gitattributes` 保留 `/gradlew` 的 LF 和 `*.bat` 的 CRLF。不要提交本地 `build/`、`run/`、`jdk/` 或密钥；游戏配置 `config/npcTranslator/config.json` 包含 API Key。

## 重要文件

- `src/main26/resources/fabric.mod.json`：客户端和 ModMenu 入口、模组 ID `hypixel-npc-and-items-translate`、依赖及版本占位字段。与 `npc_translator.mixins.json`、对应实现类保持一致。
- `build.gradle`、`gradle.properties`、`gradle-26.2.properties`、`gradle-26.3.properties`、`gradle/wrapper/gradle-wrapper.properties`：源码选择、公共和分版本依赖、发布版本及 wrapper 配置。
- `.github/workflows/build.yml`、`docs/RELEASING.md`：构建和发布矩阵。发布时更新 `mod_version`、`CHANGELOG.md`，并保证 `v<version>` 标签一致；两个目标均构建成功后才能发布。
- `docs/COLLECTING.md`：采集、校对及隐私说明；分享采集数据前检查系统消息中的玩家姓名。
- `LICENSE`、`NOTICE.md`：项目和语料采用 GPL-3.0，保留上游 MIT 声明；两个文件都会打入 jar。

## 运行环境与工具偏好

- 编译和客户端验证使用 JDK 25，Java source/target/release 与 `fabric.mod.json` 最低 Java 版本均为 25。
- 优先使用仓库自带的 Gradle wrapper，而非任意全局 Gradle。Minecraft 26.x 未混淆，项目禁用了重映射；Fabric 依赖使用 `implementation`，不要套用旧版 `modImplementation` 写法。
- wrapper 固定为带 SHA-256 校验的 Gradle 9.6.0，满足 Loom 1.17.12 的插件 API 9.5.0 要求。Fabric Loader 使用 0.20.1（旧版 0.19.3 的 MixinExtras 0.5.4 在开发客户端中出现过类型转换异常）。YACL 按目标版本选用 Fabric 版，不要恢复 1.21.4 NeoForge 编译依赖；`gradlew runClient "-PmcTarget=26.2"`／`26.3` 使用仓库内独立 `run/` 目录。PowerShell 中 `-PmcTarget` 参数需要引号。`--version` 成功不等于可以构建。
- Python 工具没有已提交的依赖清单或锁文件，`openpyxl` 未固定版本。现有工作流为 Java/Python，不要无故引入 Node/Bun 工具链。

## 测试与质量保障

`src/test/java/com/npctranslator/engine/TranslationEngineTest.java` 是不依赖测试框架的行为回归入口，覆盖 FIFO、并发热更新、自动升降、退避、证书错误不重试、取消及队列容量。Gradle 的 `engineTest`（不是默认测试发现机制）负责执行，且已接入 `check`。未配置 lint 或代码覆盖率门槛。游戏内 `/translate coverage` 统计的是翻译覆盖率，不是代码测试覆盖率。调度日志统一通过 `ModLog.ENGINE` 输出为 `(NPCTranslator) [Engine] ...`，高频调度事件默认使用 `DEBUG` 级别，禁止添加任务正文、密钥或完整 URL。

修改代码或数据后，在工具链兼容的前提下构建两个目标，并分别使用对应 Minecraft 客户端验证改动场景。重点检查：纯本地模式不请求 AI，动态数字不会残留旧值，提示框换行和颜色正常，聊天点击/悬停行为保留，真实玩家名不变。物品或整页翻译变更需测试 `N`、`V`、`M` 及重新打开菜单，确认无渲染卡顿或 Mixin 错误。

具体诊断入口：

- `/translate debug`：查看 `logs/latest.log`。
- `/translate coverage`：查看 `config/npcTranslator/missing.tsv`。
- `F8` 或 `/translate report <备注>`：查看 `config/npcTranslator/reports.txt`。

生成数据变更需检查生成差异和占位符保留情况；采集表中未填写“校对译名”或占位符不匹配的行会跳过。交付时明确说明构建阻塞和未执行的客户端场景，不得将未验证内容描述为 QA 已通过。

## 注释规范

- 写代码务必加上注释，且注释必须全部使用中文，仅保留专有名词、特定缩写和必要的技术术语。
- **多阶段/复杂方法注释规范**：长方法或多分支业务入口不得仅写一句泛泛摘要，方法头 Javadoc 必须用编号列表清晰交代执行流程、分支条件、线程切换与异常兜底，并在方法体内部对应代码块处插入同编号分段注释（`// 1.`、`// 2.`…），保证头尾一一对齐。

## 圈复杂度规范

- 全局单函数圈复杂度尽量控制在 **<= 15**（按 `1 + if/for/while/catch/case/&&/||/?:` 估算）。
- 超过红线时，优先按业务阶段、前置校验、分支路径或纯数据映射表（如使用 `Map.ofEntries(...)` 替代长 `switch`）拆解为职责单一的辅助方法，拆解后严格遵循「方法排列规范」与「多阶段/复杂方法注释规范」。

## 方法排列规范

- 编写或重构类时，类成员按以下自顶向下顺序组织，不得因重排而改变业务逻辑、静态字段初始化依赖或静态代码块顺序：
  1. 字段与常量（含 `static {}` 静态初始化块，保持原有相对顺序）
  2. 构造方法
  3. 入口方法与生命周期方法（如 `onInitializeClient`、`onInitialize`、`getModConfigScreenFactory`、`init`、`load`、`loadAsync`、`start`、`close`、`main` 等）
  4. 对外公开方法（`public` API）
  5. 包级私有 / `protected` / `private` 辅助方法，按调用方的**自顶向下（top-down）调用顺序**排列（调用方在前，被调用的辅助方法紧随其后或按首次被调用顺序依次排列）
  6. 内部类 / 内部接口 / `enum` / `record`（置于类末尾或保持不破坏嵌套结构的固定分区）
- 移动方法时必须连同其紧邻的 Javadoc、前置注释与注解一并整体移动，不得丢弃注释或修改方法体逻辑。

## 导入规范

- 除非同一文件内存在同名类歧义或命名冲突（例如同时使用两个不同包下的同名类），否则严禁在代码正文中直接书写冗余的全限定类名（FQN，如 `java.util.List`、`java.lang.reflect.Method`、`net.minecraft.client.KeyMapping.Category`），必须通过文件顶部的标准 `import` 导入后使用简名。
- 同包下的类以及 `java.lang` 包下的类可直接使用简名，无需附加包名前缀。

## 日志规范

- 全仓模组运行时日志统一通过 `com.npctranslator.log.ModLog` 写入名为 `NPCTranslator` 的 SLF4J Logger，输出格式统一为 `(NPCTranslator) [模块名] 消息`，禁止在业务代码中直接使用 `System.out`、`System.err`、`e.printStackTrace()` 或裸 `java.util.logging`。
- 日志相关的全部功能职责（模块前缀、`ModLog.isDebugMode()` / `toggleDebugMode()` 诊断开关与去重等）集中收口在 `ModLog`；业务模块不得私自封装 `logDebug`、`debugLog`、`formatLog` 等二次日志包装方法，全仓所有打日志位置统一直接采用 `ModLog.<模块>.<级别>(模板, 参数...)`。
- 预定义模块标签按大功能划分：`[Client]`、`[API]`、`[Engine]`、`[Data]`、`[Dict]`、`[HUD]`、`[Debug]`、`[Config]`、`[Collector]`、`[TTS]`。
- `engine/TranslationEngine` 直接通过 `ModLog.ENGINE` 输出调度日志，不再维护 `LogSink` / `System.Logger` 回退；高频任务流转事件（`enqueue`、`start`、`completed`、`cancel`、`cancelled-finished`、`retry`、`retry-ready`）默认使用 `DEBUG` 级别（仅写入 `logs/debug.log`），异常与队列拒绝使用 `WARN` 级别，严禁在引擎日志中输出任务正文、密钥或完整 URL。
- `/translate debug` 诊断日志通过 `ModLog.DEBUG.info(...)` 在开关开启时经 `ModLog` 去重后写入 `logs/latest.log`。

## 校验与职责拆解规范

- **前置校验与主流程分离**：当业务主方法（尤其是 `public` 入口与异步流程）开头存在多分支前置条件检查（模组开关、AI 许可门禁、服务商配置、重入防抖、文本过滤等与核心业务逻辑无关的校验）时，按职责抽离为语义清晰的 `private static` 校验/门禁辅助方法（如 `validateXxx`、`resolveUsableXxx`、`canXxx`、`shouldSkipXxx`、`requireXxx`），主方法仅保留一行卫语句早退。
- **按返回语义设计校验签名**：
  - 异步 `CompletableFuture` 入口：优先配合 `GlobalExceptionHandler.asyncSafe(...)` 收口边界，校验方法直接抛出业务异常（如 `IllegalStateException` / `TranslationException`）或返回解析校验后的对象，由 `asyncSafe` 统一转为失败 Future。
  - 同步 `void` / 返回值入口：校验方法返回 `boolean` 或返回解析校验后的目标对象（不可用返回 `null`）；与校验强绑定的错误提示/状态回退收口在校验辅助方法内部。
  - 会抛出受检业务异常（`TranslationException`）的底层客户端/网关：使用 `validateXxx(...)` / `requireXxx(...)` 集中做参数与凭证校验并抛出对应异常。
- **适度抽离与方法排列**：单行简单空值守卫可直接保留在首行；抽离出的校验方法必须遵循「方法排列规范」（紧随调用方按自顶向下顺序摆放）并补充中文 Javadoc 注释。

## 触发器边界兜底规范

- **薄 Mixin + 统一 Trigger 兜底**：18 个客户端 Mixin 保持最薄转发，不在 Mixin 内散落 `try/catch`；7 个 `trigger/` 入口与定时/事件回调统一使用 `GlobalExceptionHandler` 提供的轻量边界守卫（`runSafe`、`callSafe`、`callSafeLazy`、`asyncSafe`）拦截未捕获异常，防止异常冒泡导致客户端崩溃，并按场景每 10 秒限频记录警告日志。
- **零分配高频路径与懒加载降级**：每帧多次调用的渲染路径（如 `SurfaceTrigger`、单行提示框文本）优先使用单参方法引用重载 `callSafe(scene, fn, arg, fallback)` 避免 Lambda 对象分配；构造降级值成本较高时使用 `callSafeLazy(scene, action, fallbackSupplier)`。
- **明确降级契约**：原文改写类入口失败返回原文（`original` / `page` / `text`）；可选替换类入口失败返回 `null`；布尔判定返回 `false`；`@Redirect` 渲染拦截失败通过 `runSafe(scene, action, fallback)` 回退调用原版绘制。
