# 多核无损性能优化 v1.0.0（starsector-combat-turbo）

适用于远行星号 0.98a-RC8 和 0.98.5a-RC10。这个 Mod 在游戏启动时通过 JVM 的 `-javaagent` 参数介入，在类加载阶段改写游戏本体 `com.fs.*` 类的字节码：战斗 AI 默认按 CPU 核数使用最多 6 个工作线程并行计算，战斗和大地图里反复创建的临时对象被复用或消除。

它不改玩法数值，不降低 AI 思考频率，也不修改任何第三方 Mod 的类或 JAR。遇到版本不匹配或认不出的类结构时，补丁保留原字节码并跳过。安装或更新前请先备份存档。

下文中的 Agent 指通过 `-javaagent` 在游戏启动前运行的本 Mod 组件；补丁（patch）指对游戏本体某个类的一处字节码改动。

## 安装前先看

- 只在启动器里勾选 Mod 不会启用优化。必须运行安装脚本，或在启动参数里手动加入 `-javaagent`。
- 与 StarCore（galaxy-kernel）只能二选一，不能同时加载。StarsectorParallel 和 SSOptimizer 修改相同的游戏逻辑或调度路径，也不要同时启用。
- 本 Mod 标记为 utility，不写入存档数据，可以在已有存档中途加入，也可以从已有存档移除。移除前先运行卸载脚本。

## 安装、向老存档加入与安全移除

### 0. 解压到正确位置

把 `starsector-combat-turbo` 文件夹解压到 `<游戏根目录>/mods/`，不要改文件夹名，也不要多套一层。解压后应能看到：

```
<游戏根目录>/mods/starsector-combat-turbo/mod_info.json
```

请下载与游戏版本对应的压缩包：

| 压缩包 | 适用游戏版本 |
|---|---|
| `starsector-combat-turbo-1.0.0-0.98a.zip` | 0.98a-RC8 |
| `starsector-combat-turbo-1.0.0-0.98.5a.zip` | 0.98.5a-RC10 |

两个包里的三个 JAR 相同，只有 `mod_info.json` 里的游戏版本不同。Agent 按游戏核心类识别版本，不校验整份游戏 JAR；只改文字、字体或界面的汉化不影响识别。

### 1. 一键启用

Windows：双击 `mods\starsector-combat-turbo\install.bat`。脚本会找到游戏的启动文件，先把原文件备份成 `.bak-combatturbo-*`，再写入 Combat Turbo 的 `-javaagent` 参数。

Linux / macOS：运行 `sh install.sh --install`（需要 Java 17 或更高版本）。

然后在游戏启动器里勾选「多核无损性能优化」并启动游戏。`mods/starsector-combat-turbo/logs/combat-turbo.log` 会记录每个补丁的状态。

### 2. 向已有存档中途加入

按上一步装好并勾选 Mod，启动游戏后直接读取原来的存档即可。本 Mod 不写入存档数据，不需要新开档。

### 3. 安全移除

1. 先退出游戏。
2. Windows 双击 `uninstall.bat`；Linux / macOS 运行 `sh install.sh --uninstall`。脚本会移除 Combat Turbo 的启动参数，或把启动文件恢复到安装前的内容。
3. 看到「[还原成功]」并确认退出码为 0，或输出明确说已经没有 Combat Turbo 引用后，才在启动器里取消勾选「多核无损性能优化」，然后删除 `starsector-combat-turbo` 文件夹。存档不受影响。
4. 如果脚本给出警告或退出码 2，先不要删除文件夹。按输出里列出的文件清理仍指向 Combat Turbo 的引用，然后重新运行一次卸载。可能出现的提示包括 `REMAINING_JAVAAGENT`、`RESTORED_PREIMAGE_WITH_EXISTING_TOKEN`、`BLOCKED_AMBIGUOUS_CWD`。
5. 安装器或卸载器提到 `fr.jar`、`PatchLib` 等第三方 agent，或出现 `SKIPPED_FOREIGN_SAME_NAME_AGENT` 时，不要删除这些 JAR 或参数。它们不是 Combat Turbo 的引用。只处理指向 `combat-turbo-agent.jar` 的项。

Windows 的 `install.bat` 与 `uninstall.bat` 带参数调用时不做交互，并把安装器的退出码原样返回。退出码 0 表示成功或已满足，1 表示真实失败，2 表示仍有跳过、冲突或未清理项。请以脚本最后几行文字为准，不要只看退出码。

### 4. 忘了卸载就删了文件夹

打开 `<游戏根目录>/vmparams` 和 `starsector-core\starsector.bat`，删除包含 `combat-turbo-agent.jar` 的那一段；或者用同目录的 `.bak-combatturbo-*` 备份文件覆盖还原。只用记事本修改即可。若删除的是整个文件夹，第三方 Mod 的 `-javaagent` 参数不要动。

### 5. Fast Rendering 1.0.10 与自定义启动器

安装了 Fast Rendering 1.0.10 时，安装脚本能识别它的 `starsector-core/fr.vmparams` 和 `fr.bat`，支持跨行的 `-classpath`，并在 `-classpath` 前插入 Combat Turbo 的一行参数。Fast Rendering 自己的 `-javaagent:fr.jar`、原文件的编码和换行都会保留。两者同时运行时，`tesselator-bounds-cache` 补丁会因为同一批游戏类已被 Fast Rendering 修改而安全跳过，其余补丁照常生效。可以先用 `install.bat --dry-run` 预览将改动的文件和行，不写盘。

如果安装脚本输出 `SKIP`、`DETECTED_PRESET_NOT_EDITABLE` 或 `CONFLICT_*`，它会保留对应启动文件不改。这时可以在 `<游戏根目录>/vmparams` 或所用启动器的 JVM 参数里，在 `-classpath` / `-cp` 之前加入一行：

```text
-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar
```

上面的相对路径适用于工作目录为 `starsector-core` 的启动器。如果工作目录是游戏根目录，把路径改为 `mods/starsector-combat-turbo/agent/combat-turbo-agent.jar`；也可以写不含中文的绝对路径。使用 Miko 等第三方 Java 启动器时，把这一行加到它实际读取的参数文件中。

### 6. 命令行选项

Windows 与 Linux / macOS 的脚本都支持以下参数：

- `--dry-run`：只显示计划改动，不写文件
- `--install`：安装并写入启动参数
- `--uninstall`：移除启动参数或恢复启动文件
- `--status`：查看当前状态

Windows 写法为 `.\install.bat --install`、`.\uninstall.bat --uninstall` 等；Linux / macOS 写法为 `sh install.sh --install`、`sh install.sh --uninstall` 等。

## 游戏内快捷键面板与舰船多核图鉴（v1.0.0）

在大地图按 `Ctrl + Shift + F7` 打开控制面板（无需 LunaLib 前置，不写入存档数据），包含两个标签页：
- **运行总览与开关**：查看 Agent 状态、补丁统计、多核 AI 线程数与熔断计数，支持总开关/AI/战斗/大地图/剖析器五组配置与免重启暂停/恢复多核 AI。
- **舰船多核图鉴与隔离**：自动扫描并展示舰船缩略图与 `🟢 多核并行 / 🟡 单核加速 / 🔴 异常船` 分类（80 条/页分页），支持零修改第三方 Mod 文件的可逆内存禁刷：`🔴` 异常船可直接禁刷，`🟡` 单核船需通过红色风险提示二次确认解锁；原版、剧情、玩家舰队拥有及特殊标签舰船受硬保护。
- **启动自检弹窗**：仅在检测到全局冲突或 `🔴` 异常船时弹出一次（零冲突时 100% 静默）。
- **一键深度性能调优脚本（`tune.bat`）**：随包附带，按物理内存自动分档堆大小（4G–10G + `-Xss4m`）、按实际游戏 JRE 版本匹配低停顿 GC（Java 21+ 分代 ZGC / Java 17 Shenandoah + `-XX:+AlwaysPreTouch -XX:+DisableExplicitGC`）、落盘前自动执行 5 秒实机 `java -version` 防崩预检、自动绑定 Windows 高性能独显，并支持 `uninstall.bat` 字节级一键还原。

## v1.0.0 实机 2×2 对照基准测试与优化 Mod 兼容表

测试环境：36-Mod 极限团战（`bench_extreme_modded` 6×、880+ 舰船同种子、`Corretto 21.0.13` + `8G 分代 ZGC`，每组镜像 2 轮均值）：

| 测试组合 | 平均 FPS | 较纯原版提升 | 1% Low FPS | P99 帧时 | CPU 逻辑 (`adv_ms`) | 渲染 (`rnd_ms`) | 每帧内存分配 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 纯 36-Mod 基线 | 6.18 | — | 4.22 | 221.42 ms | 95.57 ms | 55.11 ms | 81.78 MiB |
| 36-Mod + **仅本 Mod (CT)** | **8.41** | **+36.0%** | **6.09 (+44.3%)** | **154.29 ms** | **59.10 ms (-38.2%)** | 49.19 ms (-10.7%) | **7.62 MiB (-90.7%)** |
| 36-Mod + **仅 FastRendering** | 8.75 | +41.5% | 5.44 (+28.9%) | 172.74 ms | 92.29 ms (-3.4%) | **17.94 ms (-67.4%)** | 83.93 MiB (+2.6%) |
| 36-Mod + **CT + FR 双开（推荐）** | **12.08** | **+95.4% (~2.0×)** | **7.71 (+82.7%)** | **124.25 ms (-43.9%)** | **60.33 ms (-36.9%)** | **18.11 ms (-67.1%)** | **7.19 MiB (-91.2%)** |

> **日常常规规模团战实测（~300–400 舰同场、36-Mod + CT + FR、6 倍速、关闭帧率上限）**：在同套 36-Mod + CT v1.0.0 + FR 环境（`Corretto 21.0.13` + `8G 分代 ZGC`，`vsync=false`、`fps=10000`、`time_mult=6`）下将战场缩放到贴近日常大型会战的 **平均 340.9 舰同场**（全程 306–384 舰，含平均 164.3 战机、746.3 弹丸）时，实测达到 **28.77 FPS**（1% Low **15.06 FPS**，中位帧时 `34.83 ms`，P99 `60.04 ms`，CPU 逻辑 `21.32 ms`，渲染 `11.22 ms`，每帧分配仅 **`3.69 MiB`**，GC 总停顿 `0.68 ms`，0 报错）；同环境中等规模 **平均 232.8 舰同场**（6 倍速无上限）达到 **44.85 FPS**（1% Low **29.75 FPS**，P99 `28.71 ms`，峰值 `61.92 FPS`）。注意 6 倍速每实机秒推进 6 倍模拟逻辑，在日常 1×/2× 游玩倍率下更加流畅。

> **AI Tweaks 玩家提示**：在 LunaSettings 开启 `aitweaks_use_vanilla_ai = true`（仅保留玩家辅助/武器改进，释放 CT 6 核并行）后，36-Mod + CT + FR 从 `8.02 FPS` 提升至 **`12.43 FPS`（+55.0%，1% Low +50.1%，分配 -86.4%）**；单人压测从 `20.63 FPS` 提升至 **`33.34 FPS`（+61.6%，1% Low +104.3%）**。

### 第三方优化类 Mod 实机兼容结论（非黑名单实测）
- **推荐强强联合**：`FastRendering`（GPU 渲染 + CPU 逻辑正交叠加，接近翻倍）。
- **实机完全兼容（零报错、6 核满血）**：`HyperNova`、`FR Resource Cache`、`StarFG 1.2.2`、`SpeedUp`、`Clean_Sector`、`paraFrame`、`VramOptimizer`、`PatchLib`、`GraphicsLib`、`BoxUtil`、`Particle Engine`、`LunaLib`、`LazyLib`、`MagicLib`。
- **可共存但安全降级（零崩溃）**：`MixinLib 1.2.0`（重写 20 个核心类，本 Mod 自动安全让位并关闭多核 AI 通道，建议按需取舍）。
- **底层互斥（启动期自动拦截保护、零崩溃）**：`StarCore / GalaxyKernel`、`SSOptimizer`（请勿与本 Mod 同时挂载）。

保存的个人设置位于 `saves/common/combat_turbo_user.properties.data`，重启游戏后生效。优先级为：模组默认配置 < 用户覆盖 < `-Dcombatturbo.*` 启动参数。更新时覆盖 Mod 文件夹不会丢掉这些设置。

## 1.0.0 的优化与开关

发行配置 `config/combat_turbo.properties` 默认开启 **47 个补丁**：16 项战斗核心（Wave 1–3）、13 项多核战斗 AI（1 个调度器 + 12 项并发保护）、4 项战机 AI、3 项大地图优化、11 项单线程 AI 与标量几何热路径（Wave 5）。另有 4 项可选开关默认关闭（`mod-profiler`、`wave4-ai-deferred-system-ai`、`render-contrail-cull`、`render-shaderlib-cache`）。

### 战斗核心 16 项（Wave 1–3）

| 配置键 | 作用 |
|---|---|
| `patch.collision-grid.enabled=true` | 战斗碰撞网格改为扁平存储，小集合查询不再分配临时对象 |
| `patch.listener-range-fastpath.enabled=true` | 六种武器射程查询只对同一类加载器的原版 Ship 走快径，假定查询期间无并发增删、存在性检查和列表来自同一管理器。存在性为假时不取列表，直接返回 0（加成）或 1（倍率）；自定义 Ship 仍走原版快照 |
| `patch.ship-advance-empty-modules-guard.enabled=true` | 空模块舰船跳过临时集合分配，非空时复用舰船集合 |
| `patch.repo-getlist-cache.enabled=true` | `ObjectRepository.getList` 的四槽类身份缓存；开启多核 AI 时自动加同步保护 |
| `patch.fow-reveal-zero-alloc=true` | 战争迷雾网格揭示不再为每个格子创建临时向量 |
| `patch.fow-engine-cache=true` | 战斗引擎对阵营 0/1 的战争迷雾对象做缓存 |
| `patch.ship-advance-commands-fastpath=true` | 舰船命令推进的空路径跳过，去重集合复用 |
| `patch.ai-incoming-threat-nocopy=true` | 遍历威胁组时去掉多余快照复制 |
| `patch.ai-fleet-strength-sets=true` | 舰队强度计算复用两个线程私有集合；重入使用原生 HashSet。 |
| `patch.ai-threat-eval-fastloop=true` | 威胁评估循环改为索引遍历，去掉临时向量 |
| `patch.fleet-manager-deployed-index=true` | 已部署舰队成员改用 O(1) 引用索引 |
| `patch.attack-ai-fastpath=true` | 攻击 AI 复用临时向量并加重入保护 |
| `patch.tesselator-bounds-cache=true` | 缓存边界三角化的顶点与颜色指令并重放 |
| `patch.damage-color-cache=true` | 战损与尾迹的整型 RGBA 颜色对象复用 |
| `patch.entities-a-no-boxing=true` | 实体属性归约改用原生浮点，去掉装箱 |
| `patch.task-manager-readonly-view=true` | 内部只读战斗任务查询不再复制列表 |

### 多核战斗 AI 与并发保护（Wave 4）

`patch.wave4-ai-parallel-loop=true` 和 12 项 `patch.wave4-ai-guard-*` 并发保护默认开启。结构合规的原版舰船和战机会被分到工作线程池（默认线程数为 `min(6, max(2, CPU 核数−2))`，8 核及以上为 6；可用 `-Dcombatturbo.ai.workers` 设为 1 到 32），不合规对象留在主线程。

进入战斗时，17 项必需补丁（13 项 Wave4 AI 补丁，加上 `collision-grid`、`fleet-manager-deployed-index`、`repo-getlist-cache`、`listener-range-fastpath`）全部生效才会认证并行。日志出现 `Wave 4 Dual-Lane scheduler: requested=true certified=true workers=<实际线程数> required_ok=17/17` 才表示并行已通过准入；`certified=false` 时保持单线程，并在 `reason` 中给出缺失项。运行时异常会触发整场熔断，回到单线程。

12 项并发保护是 `wave4-ai-guard-profiler`、`wave4-ai-guard-oo0o`、`wave4-ai-guard-attack-flag`、`wave4-ai-guard-bounds`、`wave4-ai-guard-mutable-stat`、`wave4-ai-guard-stat-bonus`、`wave4-ai-guard-ai-flags`、`wave4-ai-guard-ship-target`、`wave4-ai-guard-custom-data`、`wave4-ai-guard-timeout-map`、`wave4-ai-guard-dynamic-stats`、`wave4-ai-guard-behavior-commit`，在配置里对应同名的 `patch.wave4-ai-guard-*` 键。它们保护共享战斗数据、超时表、动态属性和行为提交的跨线程访问，一般不需要单独改。

挂载第三方 AI 射程监听器或自定义舰船 AI 的舰船会回到主线程。`-Dcombatturbo.wave4.perShipIsolation` 默认开启（可通过 `-Dcombatturbo.wave4.perShipIsolation=false` 关闭），用于在波前主线程上做射程/flags 快照隔离：要求 Mod 的 `WeaponRangeModifier` 与 `getAIFlags()` 遵守 Starsector 只读查询契约，冻结与快照在并行工作线程的波次开始前完成，任一准入条件失败就回到原序串行；`deferred-system-ai=false`（默认）时保持单船 `ShipSystemAIScript` 的精确原序。非 AI 阶段的监听器（例如 `DamageListener`、`AdvanceableListener`）会被放行，只有检测到第三方 AI 射程监听器或自定义舰船 AI 时才回退安全通道。

关闭多核 AI：设置 `-Dcombatturbo.patch.wave4-ai=false`，或把 `patch.wave4-ai-parallel-loop` 改为 `false`。12 项并发保护随调度器一起关闭。

### 战机 AI 四项（默认开启）

| 配置键 | 作用 |
|---|---|
| `patch.fighter-ai-target-wing-fastpath=true` | 原版仓库和分类器用 `ObjectRepository.contains` 的成员索引判断目标；非原版仓库或自定义分类器回退 `getList(Ship.class)` 列表判断。`M.fighterNeedsRefit` 直接遍历翼成员。 |
| `patch.fighter-ai-returning-race-guard=true` | 只有领机写入领队的威胁和归队共享数据；0.98a-RC8 增加 `getLeaderFlockingAI()` 空值保护；无法确认安全的机翼留在主线程。 |
| `patch.fighter-ai-leader-threat-snapshot=true` | 第一波（WAVE1）使用按 owner 分组的 2000F 舰船网格快照；第二波、串行或异常时回到原版 `getList(Ship.class)`。0.9.5 起快照直接复用原版调用方已经保存的 owner；未命中时仍由原调用方自己的 `getList` 回退。 |
| `patch.fighter-ai-missile-squad-cache=true` | 领机在只读 AI 阶段按 300F 格子查询导弹候选；第二波僚机在 350F 覆盖门限内按自身格子矩形过滤复用，覆盖不足走原版查询。 |

用 `-Dcombatturbo.patch.fighter-ai=false` 可以一次关闭全部四项，不需要关闭多核 AI 调度器。

导弹候选缓存默认走 Route B：领队自己的查询触发时才构建并发布快照。`-Dcombatturbo.fighter.missileCacheMode=always` 对应 Route A，在 `advance` 入口提前构建快照。R3 实测 Route A 没有在两对 Extreme 测试中都优于 Route B（两对均值 19.221 对 20.934 FPS），所以默认保留 Route B。

### 大地图三项

- `patch.campaign-market-fastpath=true`：市场列表私有数组快照与稀疏 `MutableStat` 折叠。
- `patch.campaign-entity-scripts-empty-guard=true`：脚本集合为空时跳过临时副本分配。
- `patch.campaign-memory-empty-guard=true`：跳过已确认空的过期或必需记忆条目遍历。

### 单线程 AI 与标量几何热路径十一项（Wave 5，默认开启）

| 配置键 | 作用 |
|---|---|
| `patch.ai-escort-single-read=true` / `patch.ai-escort-single-read-sequence=true` | 护航 AI 单次读取与序列缓存，减少重复查询 |
| `patch.ai-threat-memo=true` | 威胁查询结果记忆化复用（`ExclusiveThreatMemo` + 跳过冗余查找） |
| `patch.ai-fast-flag-slots=true` | 原版 `ShipwideAIFlags` 高频标志位走定长槽位快径 |
| `patch.ai-fast-dynamic-stats=true` / `patch.ai-fast-dynamic-dp=true` | 高频动态属性与部署点计算快径 |
| `patch.ai-fast-weapon-tag=true` | 武器标签检查零分配快径 |
| `patch.ai-listener-manager-fastbits=true` | 监听器管理器位掩码快筛（0 偏差差分验证通过） |
| `patch.ai-ship-shuttlepod-cache=true` | 穿梭艇/舰船状态快速缓存 |
| `patch.ai-ship-weapon-summary=true` | 单船武器摘要缓存，跳过无关武器循环 |
| `patch.geom-scalar-fastpath=true` | 纯标量几何快径（`oOOO` 点到线/线段相交 + `Bounds` 射线求交） |

### 退役项与开发诊断

0.9.5 从发行配置和游戏内面板移除了五项实验补丁：Wave 5 的两项渲染合批 `render-sprite-batch`、`render-engine-flame-batch`，以及 `campaign-pattern-cache`、`campaign-reach-economy-cache`、`campaign-fleet-broadphase`。普通配置里即使还写着这些键也不会生效，Agent 会忽略并记录一条警告。只有开发诊断显式设置 `-Dcombatturbo.dev.allowRetiredExperimental=true` 后，才能单独测试这些补丁，不建议玩家开启。

`telemetry.enabled` 与 `patch.method-timing.enabled` 两个诊断键也从发行配置移除。`patch.mod-profiler=false` 仍随包提供，只支持 0.98a-RC8，默认关闭。

### 配置文件与优先级

- 默认配置是 `config/combat_turbo.properties`。也可以用 `-javaagent:<agent jar>=<配置路径>` 指定另一份：绝对路径直接使用，相对路径以游戏 JVM 的启动工作目录为基准，不是相对 Mod 或 Agent JAR。
- `enabled=true` 是总开关，设为 `false` 可停用全部补丁。
- `verify.bytecode=true`：设为 `false` 会直接停止所有转换，不会绕过安全校验。
- `log.level=INFO`，`log.path=logs/combat-turbo.log`：日志路径相对 Mod 目录，留空则写到 stderr。
- 游戏内面板保存的覆盖文件位于 `saves/common/combat_turbo_user.properties.data`。
- 启动参数 `-Dcombatturbo.patch.<id>=true|false` 优先于配置文件，也优先于面板保存的用户覆盖。修改配置或 JVM 参数后重启游戏生效。

## 历史版本实测性能参考（v0.9.4 / v0.9.5）

> 注：v1.0.0 最新 36-Mod 2×2 正交对照、日常 ~340.9 舰 6 倍速无上限、AI Tweaks 双实测及 11 项优化 Mod 实机验证请见本文上方 **「v1.0.0 实机 2×2 对照基准测试与优化 Mod 兼容表」**。下方保留 v0.9.4 / v0.9.5 早期单场景历史数据供追溯。

「1% Low」是最慢 1% 帧的平均帧率；「P99 毫秒」表示 99% 的帧不超过该耗时。

表中 CT 指 Combat Turbo，FR 指 Fast Rendering 1.0.10，HN 指 Hypernova 1.9.11；括号里的箭头表示 Mod 的加载顺序。

### Phase 2 与 Phase 4：原版、仅 CT 与常见组合

| 阶段 | 配置 | 平均 FPS | 1% Low | P99 毫秒 | 分配 MiB/s |
|---|---|---:|---:|---:|---:|
| Phase 2（v0.9.4） | 原版基线 | 28.81 | 16.89 | 55.84 | 348.20 |
| Phase 2（v0.9.4） | 仅 Combat Turbo | 35.74 | 19.71 | 46.02 | 66.20（-81.0%） |
| Phase 2（v0.9.4） | CT + Clean Sector 0.2.6 + SpeedUp 1.2.2 | 37.70 | 22.66 | 41.68 | 64.82 |
| Phase 2（v0.9.4） | CT + Fast Rendering 1.0.10（CT→FR） | 51.64 | 24.23 | 37.16 | 92.58 |
| Phase 2（v0.9.4） | CT + Fast Rendering 1.0.10 + Hypernova 1.9.11（CT→HN→FR） | 54.67 | 27.32 | 33.98 | 97.39 |
| Phase 4（v0.9.5） | 原版基线 | 28.81 | 14.71 | 62.01 | 352.54 |
| Phase 4（v0.9.5） | 仅 Combat Turbo | 36.36 | 21.56 | 43.41 | 65.67（-81.4%） |
| Phase 4（v0.9.5） | CT + Clean Sector 0.2.6 + SpeedUp 1.2.2 | 47.42 | 28.68 | 31.82 | 81.85 |
| Phase 4（v0.9.5） | CT + Fast Rendering 1.0.10（CT→FR） | 65.76 | 29.63 | 29.35 | 117.05 |
| Phase 4（v0.9.5） | CT + Fast Rendering 1.0.10 + Hypernova 1.9.11（HN→FR→CT） | 67.92 | 32.76 | 26.76 | 117.85 |

仅 Combat Turbo 相对各自阶段的原版基线：Phase 2 平均 FPS 从 28.81 升到 35.74（+24.1%），Phase 4 从 28.81 升到 36.36（+26.2%）；分配速率分别下降 81.0% 和 81.4%（348.20→66.20、352.54→65.67 MiB/s）。

读这些数字时注意：

- 组合臂的 FPS 是整套组合的输出，包含 Clean Sector、SpeedUp、Fast Rendering、Hypernova 等 Mod 自身的作用，不是 Combat Turbo 单独带来的提升，也不是 v0.9.5 相对 v0.9.4 的升级收益。两阶段之间只有“仅 Combat Turbo”可以直接对照版本：35.735→36.356 FPS，+1.74%。
- Phase 4 的 CT→FR 与 FR+HN+CT 组合相比 Phase 2 还改变了平均弹丸数（CT→FR 少约 12.8%）和加载顺序（CT→HN→FR 变成 HN→FR→CT）。因此 65.76 和 67.92 FPS 不能写成新版本自身提速 +27% / +24%。
- Phase 2 的仅 CT 与基线每帧模拟量也不完全一致（平均弹丸 361.8 对 286.3，平均舰船 289.9 对 297.7），又是单次运行。分配下降与性能方向可信，具体百分比不要当作严格的因果效应。

### 战机 AI 的 R3 串行 A/B 测试

R3 有 10 个测试臂（8 个 1000 帧战斗臂与 2 个启动冒烟），其中 0.98.5a-RC10 的启动冒烟重试了一次，共启动 11 次；全程严格单进程串行。测试对象是四项 FighterAI 优化组成的默认 Route B 对关闭（`-Dcombatturbo.patch.fighter-ai=false`）。Extreme 的两对交错执行，Stress 做一对。

| 场景 | 战机 AI | 平均 FPS | 1% Low | P99 毫秒 | 战斗推进毫秒 | 渲染毫秒 | 每帧分配字节 |
|---|---|---:|---:|---:|---:|---:|---:|
| Extreme 第 1 对 | 关闭 | 19.377 | 10.720 | 79.372 | 27.582 | 15.573 | 4,216,857 |
| Extreme 第 1 对 | Route B（默认） | 18.457 | 9.738 | 91.933 | 28.650 | 16.786 | 4,473,263 |
| Extreme 第 2 对 | 关闭 | 18.515 | 10.891 | 80.913 | 28.372 | 16.933 | 4,405,201 |
| Extreme 第 2 对 | Route B（默认） | 23.410 | 14.306 | 67.202 | 23.452 | 12.593 | 4,490,643 |
| Stress 单对 | 关闭 | 36.544 | 19.919 | 45.836 | 12.535 | 11.408 | 1,901,065 |
| Stress 单对 | Route B（默认） | 48.288 | 26.824 | 33.826 | 8.908 | 8.981 | 1,841,297 |

把两对 Extreme 合起来平均：关闭 18.946 FPS，Route B 20.934 FPS（+10.49%），1% Low 从 10.806 升到 12.022。但两对方向不一致：第 1 对的 Route B 平均 FPS 低 4.75%，第 2 对高 26.44%。Stress 单对的平均 FPS 从 36.544 升到 48.288（+32.14%），没有第二次重复。

测量时段漂移披露：关闭配置从第 1 对到第 2 对，平均 FPS 从 19.377 降到 18.515（-4.45%），战斗推进时间多 0.790 毫秒，渲染时间多 1.360 毫秒。测试没有采集 CPU / GPU 频率计数器，因此这些偏移不能归因于硬件频率，只能如实记为测量时段与负载漂移，也不能当作补丁效果。每帧模拟量并不完全一致：Extreme 的关闭/Route B 平均舰船数为 811.5/791.4，Stress 为 294.5/304.4；战机数为 590.3/569.9 和 167.6/179.8。A/B 判断以同一对内的比较为主，两对之间的基线差异见上。

数据边界：R3 的开启臂四项 FighterAI 补丁全部 `APPLIED`，目标查找回退 0 次，导弹候选缓存有发布和第二波命中。R3 数据属于第 3 轮修复构建（Fix Pass #3）；第 4、5 轮修复没有重跑战斗基准，所以上面的 FPS 不是最终重建包的复测值。

## 兼容性与已知边界

### 双版本

支持 0.98a-RC8 与 0.98.5a-RC10。两个发行包包含同一套三个 JAR，只有 `mod_info.json` 的 `gameVersion` 不同；Agent 按核心类结构识别版本，不依赖整份游戏 JAR 的哈希。

0.98.5a-RC10 的 R3 启动冒烟（150.627 秒，Corretto 21）第二次重试通过：Wave4 认证 6 个工作线程并达到 `required_ok=16/16`，四项 FighterAI 补丁全部 `APPLIED`，`SKIPPED_STRUCTURAL` 0 条，类加载错误 0。第一次启动时 `returning-race-guard` 与 `missile-squad-cache` 尚未提交，停在 `WAITING`；第二次重试的结果见上。该验证只覆盖启动阶段，没有与 RC8 同口径的战斗 FPS 对照；0.98a-RC8 的完整战斗基准见上一节。

### Java 版本

支持官方 Java 17，并实机验证 Java 21（Corretto 21.0.13）与 Java 24（Temurin 24.0.2+12，v1.0.0 单人压测 48.35 FPS、0 报错）。要启用全部 **47 项**默认优化（含最多 6 线程的战斗 AI），请使用 Java 17 / 21 / 24。搭配随包附带的 `tune.bat` 可按当前游戏 JRE 自动匹配分代 ZGC（Java 21+）或 Shenandoah（Java 17），并按物理内存自动分档堆大小（4G–10G，上限 10G 以保住 Compressed OOPs，避免盲目分配 ≥32G 导致性能倒退）。

在会强制检查 `-javaagent` 改写后类成员名的 JVM（实测 Temurin 25 与 Temurin 26 都是 `strict=true`）上，Combat Turbo 启动时打印 `CflhNameVerifierProbe: strict=<true|false> java=<主版本> vendor=<厂商>`，并在每次改写后再次检查输出字节。含原版点号混淆成员名（例如 `String.super`）的类会被主动拒绝并记为 `SKIPPED_STRUCTURAL`，避免 `ClassFormatError`；不含点号的类可以继续生效。

实测覆盖：R3 在 Temurin 25、0.98a 上做 50 秒启动冒烟，`strict=true java=25`，日志中有 19 条 `SKIPPED_STRUCTURAL`，`ClassFormatError` 0、CT ERROR 0、崩溃 0。早期 v0.9.5 矩阵在 Temurin 25 与 Temurin 26 上各做了一次 50 秒无基准探针的启动冒烟，两次都是 `strict=true`，各记录 16 条 `SKIPPED_STRUCTURAL`，类加载错误 0。这些只覆盖启动窗口，不代表 Java 25/26 下所有战斗补丁路径都可用；要完整收益仍建议使用 Java 17 / 21 / 24。

### StarCore（galaxy-kernel）是硬冲突

StarCore 与 Combat Turbo 不能同时加载，只能二选一。不要在启动链里同时放 StarCore 的 `-javaagent:galaxy-kernel-agent.jar` 和 Combat Turbo 的 `-javaagent:...combat-turbo-agent.jar`。本 Mod 是 3 个 JAR 的布局（agent、installer、mod），与 StarCore 共用 `io.combatturbo.agent.AgentMain` 入口类时，两种加载顺序不等价：

- StarCore 在前：Combat Turbo 报告 `CONFLICT_STARCORE_DETECTED`，不生效、不注入补丁。StarCore 不因这个冲突锁被挡住，但这不代表它的其他兼容性已经完整验证，也不代表保证 StarCore 注入成功。
- Combat Turbo 在前：两者通过共享的 `io.combatturbo.agent.AgentMain` 类与冲突锁一起停止，双方都不注入补丁。

受支持的启动链只有一条：保留 Combat Turbo 时，启动参数里只放它自己的 `-javaagent`，也就是 `install.bat` 或 `install.sh --install` 写入的那一条。要使用 StarCore，先完整卸载 Combat Turbo。

### 其他 Mod 与渲染（v1.0.0 实机验证）

- **BoxUtil / GraphicsLib / Particle Engine 等常见前置与渲染 Mod**：v1.0.0 已在 36-Mod 完整实机矩阵及 11 项优化 Mod 实机探针中通过验证（零 CT 报错、6 核满血）。47 项默认补丁中 46 项只处理 CPU、AI 和大地图逻辑；`tesselator-bounds-cache` 仅缓存 CPU 顶点数组并在检测到 FastRendering 已接管同类时自动安全让位。AI 工作线程不接触 OpenGL，也不修改第三方 Mod 的类。
- **AI Tweaks（v1.0.0 实机复测）**：AI Tweaks 默认会接管全图舰船的 `BasicShipAI` 并产生较多对象分配，同时让被接管的舰船回到安全通道。在游戏内 LunaSettings 把 AI Tweaks 的「仅启用玩家辅助」（`aitweaks_use_vanilla_ai = true`）打开后，可保留自动瞄准、护盾辅助等玩家功能，同时释放 CT 6 核并行加速——v1.0.0 实测 36-Mod + CT + FR 从 `8.02 FPS` 升至 **`12.43 FPS`（+55.0%）**，单人压测从 `20.63 FPS` 升至 **`33.34 FPS`（+61.6%）**。
- 不要与 StarsectorParallel、SSOptimizer、StarCore（galaxy-kernel）同时启用，它们修改相同的游戏逻辑或调度路径（启动期硬冲突拦截保护，零崩溃）。
- 内置重定位的 ASM 9.9.1（`io.combatturbo.shaded.org.objectweb.asm.*`），避免与 Mod 自带 ASM 冲突；已在 36-Mod（含 GraphicsLib、BoxUtil、Particle Engine、LazyLib、MagicLib、LunaLib、Nexerelin、Industrial.Evolution、Ship Mastery System、Quality Captains、StarLords、Tahlan Shipworks、UNGP 等）与 11 项优化 Mod 实机矩阵中完成验证。

## 源码构建与验证（开发者）

在 `agent-mod/` 目录下运行：

```powershell
.\build.ps1
.\test.ps1
```

- `build.ps1` 以 `--release 17` 编译，使用本地 ASM 9.9.1 并重定位到 `io.combatturbo.shaded.org.objectweb.asm.*`。发行 JAR 不含游戏本体类、LWJGL 类、测试替身或未重定位的 ASM 类。
- `test.ps1` 自动在 Corretto JDK 21 与 Zulu JRE 17.0.10 两个运行时下执行字节码三级校验（`CheckClassAdapter`、`BasicVerifier`、无反射 `SimpleVerifier`）、发行审计、双 Agent 重转换共存、安装器用例和单元/集成测试，并包含 `.bat` 编码检查（无 BOM、仅 CRLF）。可用 `TURBO_JDK_BIN`、`TURBO_GAME_ROOT`、`TURBO_BUILD_JAVA` 覆盖默认工具路径。
- 运行 `build.ps1` 生成 `dist/starsector-combat-turbo/`。设置 `TURBO_GAME_ROOT` 指定支持的游戏目录，构建脚本自动匹配 `mod_info.json` 的 `gameVersion`；也可用 `TURBO_GAME_VERSION` 显式设置发行元数据，此变量不会改变 Agent 运行时的版本识别。
- 两个游戏版本的离线测试都通过后，再运行 `package-release.ps1`。它从这一次构建生成两个 ZIP，验证目录、元数据、三个 JAR 的 SHA-256 与两个 BAT 的编码，并输出两个 ZIP 的 SHA-256。

许可协议见同目录 `LICENSE`（MIT）与 `THIRD-PARTY-ASM.txt`（ASM BSD 3-Clause），版本变更见 `CHANGELOG.md`。

### Wave 5 v2: offline-certified observation (default off)
`patch.render-v2-diag=true` observes the pinned RC8/RC10 stock render paths; it does not enable either retired batching patch, modify a GL call, or submit geometry. Unknown origins/drift and incomplete carrier sets do not admit an observation frame. `-Dcombatturbo.render.v2.mode=counts` disables clocks. The default is timed. `-Dcombatturbo.render.v2.windowFrames=N` emits per completed window (0: shutdown only). See `docs/wave5_v2/WAVE5_V2_STAGE0_1_REPORT.md` for coverage and measurement boundaries.
