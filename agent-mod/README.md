# 多核无损性能优化 v0.9.4（Starsector Multicore Optimizer）

适用于远行星号（Starsector）`0.98a-RC8`和 `0.98.5a-RC10`的战斗与战役地图性能优化框架。

本 Mod 通过 JVM `-javaagent` 在类加载阶段对游戏本体核心类（`com.fs.*`）进行结构校验后的无损字节码优化，**不修改游戏玩法数值、不降低 AI 思考频率、保留全部五档军官性格权重、不修改任何第三方 Mod 的类或 JAR 文件**。所有补丁均采用 Fail-Open 设计：遇到不匹配的版本或未知类结构时自动保留原码，这些校验不等于已验证每种模组组合；安装前请保留存档备份。

---

## 玩家安装、安全中途加入与安全移除（Windows / Linux / macOS）

### 前置说明（必读）
1. 本 Mod 需要通过 JVM `-javaagent` 参数在游戏启动前介入，仅在启动器勾选 Mod 不会启用优化。
2. 建议保持本 Mod 文件夹名为纯英文 `starsector-combat-turbo`（不要改名或套多层目录），解压后结构应为：
   `<游戏根目录>/mods/starsector-combat-turbo/mod_info.json`
3. 请下载与游戏版本对应的压缩包：`starsector-combat-turbo-0.9.4-0.98a.zip` 对应 **0.98a-RC8**，`starsector-combat-turbo-0.9.4-0.98.5a.zip` 对应 **0.98.5a-RC10**。两包的三个 JAR 完全相同，只为启动器匹配而设置不同的 `mod_info.json` 游戏版本。Agent 根据核心类识别版本，不校验整份游戏 JAR；仅改文字、字体或界面的汉化不影响识别。

### 方式一：双击一键向导（推荐，Windows）
1. **安装与启用（支持老存档中途加入）**：
   - 将 `starsector-combat-turbo` 文件夹解压到 `<游戏根目录>\mods\` 下。
   - **双击本目录的 `install.bat`**，向导会自动检测游戏启动文件、先生成 `.bak-combatturbo-*` 备份，再写入启动参数。
   - 打开游戏启动器，勾选 **「多核无损性能优化」**（已标记 `utility: true`，不写入任何存档数据）。
   - 启动游戏即可生效。可在 `mods/starsector-combat-turbo/logs/combat-turbo.log` 看到各补丁 `APPLIED` 状态。
2. **安全移除 / 移动游戏目录前**：
   - **先双击本目录的 `uninstall.bat`**，一键清除启动参数并还原所有启动文件；
   - **再**在启动器中取消勾选「多核无损性能优化」并删除本文件夹（不会影响任何存档）。
3. **忘了先卸载、直接删文件夹导致游戏打不开怎么办？**
   - 用记事本打开游戏根目录的 `vmparams`（及 `starsector-core\starsector.bat`），删掉包含 `combat-turbo-agent.jar` 的那一段即可；或者直接用同目录下自动生成的 `.bak-combatturbo-*` 备份文件覆盖还原。

### 命令行模式（Linux / macOS 或进阶用户）
`install.bat` 与 `uninstall.bat` 带参数调用时保持纯命令行非交互行为，支持 `--dry-run`、`--install`、`--uninstall`、`--status`：
- **Windows**：
  ```powershell
  .\install.bat --dry-run
  .\install.bat --install
  .\uninstall.bat --uninstall
  .\install.bat --status
  ```
- **Linux / macOS**（需 Java 17+）：
  ```bash
  sh install.sh --dry-run
  sh install.sh --install
  sh install.sh --uninstall
  ```
### 方式二：手动配置 `vmparams`（适合自定启动器 / Miko / TriOS 用户）
如果自动安装器跳过（`SKIP`）了自定义包装脚本，可在游戏根目录的 `vmparams`（或所用启动器的 JVM 参数栏）中，在 `-classpath` / `-cp` 之前加入一行（确保工作目录为 `starsector-core` 时使用相对路径）：
```text
-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar
```
如使用根目录 `.bat` 或第三方启动器且工作目录为游戏根目录，请将路径调整为 `mods/starsector-combat-turbo/agent/combat-turbo-agent.jar`（或无中文的绝对路径）。

---

## 游戏内快捷键控制面板（0.9.3 新增）

- **大地图按 `Ctrl + Shift + F7`**：打开原生风格控制面板（无需 LunaLib 前置、零反射、不写入存档）。可查看 Agent 是否挂载成功、补丁生效统计、多核 AI 状态，并提供 6 组顶层开关、免重启暂停/恢复多核 AI、保存、恢复默认与写入诊断日志按钮。
- 面板保存的用户设置位于 `saves/common/combat_turbo_user.properties.data`；重启后生效，优先级为「模组默认配置 < 用户覆盖 < `-Dcombatturbo.*` 参数」。更新覆盖 Mod 文件夹不会丢失个人设置。

---

## 与常见大型 Mod 联装说明

- **混装目标版本**：PatchLib 1.1.2、LunaLib 2.1.0、MagicLib 1.6.3、GraphicsLib 1.12.4、LazyLib 3.0。各依赖需选用支持你的游戏版本的发行包；离线重转换测试不能替代整套模组的实机混装测试。

- **与 `BoxUtil`（0.98a）共存说明**：`BoxUtil` 基于 OpenGL 4.3 渲染管线，不使用 `-javaagent` 也不修改 `com.fs.*`。本 Mod 默认开启的 31 项优化中 30 项为纯 CPU / AI / 大地图逻辑，唯一的三角化缓存仅缓存 CPU 顶点数组并原样回放 `GL11` 调用，6 个 AI 工作线程从不接触 OpenGL，且不修改任何 `org.boxutil.*` 类。即使手动开启默认关闭的实验性渲染合批（仅限 0.98a），也有 GL 4.1+ 着色器管线、FBO 与多纹理状态自动回退守卫。
- **已知互斥 Mod**：`StarsectorParallel`、`SSOptimizer`（均修改同一类游戏核心战斗逻辑或调度路径，请勿同时启用）。
- **纯引擎边界**：本 Mod 只转换 `com.fs.*` 游戏本体类，不改写第三方 Mod。设计上面向 `GraphicsLib`、`BoxUtil`、`Particle Engine`、`LazyLib`、`MagicLib`、`LunaLib`、`Nexerelin`、`Industrial.Evolution`、`Ship Mastery System`、`Quality Captains`、`StarLords`、`Tahlan Shipworks`、`UNGP` 等常见大型 Mod 组合；内置重定位的 ASM 9.9.1（`io.combatturbo.shaded.org.objectweb.asm.*`），减少与模组自带 ASM 的冲突；离线共存测试不等于验证所有运行时加载顺序。
- **Java 版本兼容性**：全面支持官方 Java 17 以及 Java 21 / 23 / 24。v0.9.4 已升级内嵌 ASM 至 9.9.1 并改为纯字节流类头解析（支持 class file major 70+），同时对 Java 26 等会无视 `-noverify`、强制校验 `-javaagent` 修改类字段名的 JVM 自动跳过含原版点号混淆成员名（如 `String.super`）的核心类以防崩溃；如需启用全部 31 项优化（含 6 核战斗 AI 并行），请使用 Java 17 / 21 / 23 / 24。
- **0.9.2 并发修复**：保护原版 AI 共用的战斗数据、超时表和动态属性首次创建；保留合规 `BasicShipAI` 六线程调度。渲染批处理仍默认关闭。
- **0.9.1 多核 AI 并发隔离与兼容性**：双通道 6 核原版 AI 调度器（Dual-Lane）采用按波次写前快照隔离跨舰 `ShipwideAIFlags` 与 `Ship.shipTarget` 读取，同时细分检查舰船挂载的监听器，放行 `Ship Mastery System` 等 Mod 挂载的非 AI 阶段监听器（如 `DamageListener` / `AdvanceableListener`），仅在检测到第三方 AI 射程监听器或自定义舰船 AI 时自动切回单线程安全通道。
- **与 `AI Tweaks` 联装建议**：`AI Tweaks` 会接管全图舰船的 `BasicShipAI` 并产生大量对象分配，同时让接管舰船回落到安全通道。如果希望保留 `AI Tweaks` 的玩家辅助功能（自动瞄准/护盾辅助等）同时享受本 Mod 完整的 6 核原版 AI 加速与低 GC 分配，可在游戏内 LunaSettings 中将 `AI Tweaks` 的「仅启用玩家辅助」（`aitweaks_use_vanilla_ai`）设为开启。

---

## 配置与按项排查

默认配置文件位于 `config/combat_turbo.properties`（也可通过 `-javaagent:<jar>=<配置路径>` 指定；绝对路径直接使用，相对路径以游戏 JVM 的启动工作目录为基准，不是相对 Mod 或 Agent JAR；Windows 建议传入不含中文的参数路径，可用相对路径）。修改配置或 JVM `-Dcombatturbo.patch.<id>=true|false` 参数后需重启游戏生效；JVM 参数优先级高于配置文件。

- 总开关：`enabled=true`（设为 `false` 可一键停用全部补丁）。
- 字节码校验：`verify.bytecode=true`（设为 `false` 将直接停止所有转换，不会绕过安全校验）。
- 日志路径：`log.path=logs/combat-turbo.log`（相对 Mod 目录或绝对路径；留空则输出到 `stderr`）。

### 默认开启的 15 项战斗核心优化（Wave 1–3）

| 配置键 | 作用 |
|---|---|
| `patch.collision-grid.enabled` | 战斗碰撞网格扁平化存储与零分配小集合查询 |
| `patch.listener-range-fastpath.enabled` | 六个武器射程监听器查询的空路径快速返回 |
| `patch.ship-advance-empty-modules-guard.enabled` | 空模块舰船跳过临时集合分配，非空复用舰船集合 |
| `patch.repo-getlist-cache.enabled` | `ObjectRepository.getList` 四槽类身份缓存（开启多核 AI 时自动同步保护） |
| `patch.fow-reveal-zero-alloc` | 战争迷雾网格揭示无临时向量分配循环 |
| `patch.fow-engine-cache` | 战斗引擎阵营 0/1 战争迷雾对象缓存 |
| `patch.ship-advance-commands-fastpath` | 舰船命令推进空路径跳过与去重集合复用 |
| `patch.ai-incoming-threat-nocopy` | 威胁组遍历免多余快照复制 |
| `patch.ai-threat-eval-fastloop` | 威胁评估循环索引遍历与临时向量消除 |
| `patch.fleet-manager-deployed-index` | 已部署舰队成员 O(1) 引用索引 |
| `patch.attack-ai-fastpath` | 攻击 AI 临时向量复用与重入保护 |
| `patch.tesselator-bounds-cache` | 边界三角化顶点与颜色指令缓存重放 |
| `patch.damage-color-cache` | 战损与尾迹整型 RGBA 颜色对象复用 |
| `patch.entities-a-no-boxing` | 实体属性归约原生浮点去装箱 |
| `patch.task-manager-readonly-view` | 内部只读战斗任务查询免列表拷贝 |

### 默认开启的多核战斗 AI 与大地图无损优化（Wave 4–5）

- **双通道 6 核原版战斗 AI 调度器**（`patch.wave4-ai-parallel-loop` 及 12 项并发守卫 `wave4-ai-guard-*`）：默认开启，自动按运行时结构与监听器安全合同将合规原版舰船与战机分配到工作线程池（默认 6 线程，可用 `-Dcombatturbo.ai.workers=<N>` 调整）；不合规对象自动走主线程安全通道，异常自动整场熔断回退。
- **3 项无损大地图分配消除补丁**（历史旧版实机 45 游戏日巡航总分配下降 25%–43%）：
  - `patch.campaign-market-fastpath=true`：精准市场列表私有数组快照与稀疏 `MutableStat` 折叠。
  - `patch.campaign-entity-scripts-empty-guard=true`：空脚本集合跳过临时副本分配。
  - `patch.campaign-memory-empty-guard=true`：跳过已证实为空的过期/必需记忆条目遍历。

### 可选/实验性开关（默认关闭）

RC10 已移植正则缓存，未移植的 reach/fleet 宽相、Mod 性能剖析和两项渲染合批即使手动开启也会保留原版路径。

可通过配置文件或 `-Dcombatturbo.patch.<id>=true` 单独开启（组覆盖开关：`-Dcombatturbo.patch.wave4-campaign=true` / `-Dcombatturbo.patch.wave5-campaign=true` / `-Dcombatturbo.patch.wave5-render=true`，单项参数优先）：

- `patch.campaign-reach-economy-cache=false`：大地图可达性/经济路径缓存（超空间长距离巡航按需开启）。
- `patch.campaign-fleet-broadphase=false`：大地图舰队宽相空间网格（极高舰队密度后期档按需开启）。
- `patch.campaign-pattern-cache=false`：复用两个固定高亮标签正则。
- `patch.mod-profiler=false`：轻量实时按 Mod 耗时剖析器（仅诊断定位卡顿 Mod 时开启，日常游玩保持关闭；可选 `-Dcombatturbo.profiler.denyPrefix` 过滤路径前缀）。
- `patch.render-sprite-batch=false`、`patch.render-engine-flame-batch=false`：实验性 OpenGL VBO 批处理（现代显卡驱动下收益已触及边际效应，保留为可选开关；支持 `-Dcombatturbo.render.forceNoVBO=true` 与 `-Dcombatturbo.render.telemetry=true`）。
- `patch.method-timing.enabled=false`：合成计时探针（仅开发测试使用）。

---

## 源码构建与验证（开发者）

在项目 `agent-mod/` 目录下运行：
```powershell
.\build.ps1
.\test.ps1
```
- 构建目标 `--release 17`，零外部下载，使用本地 ASM 9.9.1 并重定位至 `io.combatturbo.shaded.org.objectweb.asm.*`；发行 JAR 不含任何游戏本体类、LWJGL 类、测试替身或未重定位 ASM 类。
- `test.ps1` 自动在 Corretto JDK 21 与 Zulu JRE 17.0.10 双运行时下执行字节码三级校验（`CheckClassAdapter` + `BasicVerifier` + 无反射 `SimpleVerifier`）、发行审计、双 Agent 重转换共存、安装器用例与全部单元/集成测试；可用 `TURBO_JDK_BIN`、`TURBO_GAME_ROOT`、`TURBO_BUILD_JAVA` 覆盖默认工具路径。
- 许可协议见同目录 `LICENSE`（MIT）与 `THIRD-PARTY-ASM.txt`（ASM BSD 3-Clause），版本变更见 `CHANGELOG.md`。


## 从源码构建与打包

- 运行 `build.ps1` 生成 `dist/starsector-combat-turbo/`。设置 `TURBO_GAME_ROOT` 指定支持的游戏目录，构建脚本自动匹配 `mod_info.json` 中的 `gameVersion`。也可用 `TURBO_GAME_VERSION` 显式设置发行元数据，此变量不会改变 Agent 运行时的版本识别。
- 两个游戏版本的离线测试都通过后，再运行 `package-release.ps1`。它从这一次构建生成两个 ZIP，验证目录、元数据与三个 JAR 的 SHA-256，并输出两个 ZIP 的 SHA-256。
