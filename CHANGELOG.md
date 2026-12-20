# Changelog

## 0.9.5

- **四项原版战机 AI 优化默认开启**（`-Dcombatturbo.patch.fighter-ai=false` 可一次关闭四项）：
  - `fighter-ai-target-wing-fastpath`：`FighterAI.isValidTarget` 用原版仓库成员索引 `ObjectRepository.contains` 做 O(1) 目标判断；非原版仓库或自定义分类器回退 `getList(Ship.class).contains`，`M.fighterNeedsRefit` 直接遍历 `getMembers`。
  - `fighter-ai-returning-race-guard`：只让领机写入领队的 threat/flocking 共享数据，0.98a-RC8 增加 `getLeaderFlockingAI()` 空值保护，无法确认安全的机翼留在主线程。
  - `fighter-ai-leader-threat-snapshot`：WAVE1 按 owner 预建 2000F 舰船网格快照，第二波、串行执行或异常时回退原版 `getList(Ship.class)`。
  - `fighter-ai-missile-squad-cache`：WAVE1 领机按 300F 格子查询导弹候选，WAVE2 僚机在 350F 覆盖门限内按自身格子矩形过滤复用，超出覆盖走原版查询；只在 `FastGridState` 只读 AI 阶段生效。
  - 默认沿用 Route B：领队自己的导弹查询触发时才构建并发布快照。`-Dcombatturbo.fighter.missileCacheMode=always` 对应 Route A，在 `advance` 入口提前构建快照。R3 两对 Extreme 实测 Route A 未在两对中都优于 Route B（两对均值 19.221 对 20.934 FPS），Route A 不升为默认。
- **威胁快照的精确性修复**：
  - M06-R5：`ThreatShipSnapshotPatch` 复用原版调用方已经保存在局部变量里的 owner，不再重复调用可被覆盖的 `Ship.getOwner()`；按两版原版字节码定位 owner 槽位，遇到槽位被改写、跳转绕过定义等结构漂移就拒绝改写。
  - M06：`tryQuery` 只提供候选结果；未命中、异常或候选为空时，由原调用方自己的 `ObjectRepository.getList` 路径回退，保留原列表引用、异常对象与 null 语义，非空候选才跳过原调用。
  - M04：按补丁、类加载器和载体记录已接受状态；重转换时若候选字节变化、inspect 未命中或校验失败，就撤销对应载体的授权，之后可重新接受，失败时不发布改写字节。
  - M05：离场成员准备时核对原版 `ai.ship` 与 `ai.wing` 的身份绑定；绑定不一致的机翼不进入离场快路径，避免用错舰船身份做判断。
- **通用安装器扩展**：支持跨行 `-classpath` / `-cp` 参数解析，识别 Fast Rendering 1.0.10 的 `starsector-core/fr.vmparams` 与 `fr.bat` 布局，并在其跨行参数文件的第 67 行 `-classpath` 前插入单个 Combat Turbo `-javaagent`；原 `-javaagent:fr.jar`、BOM 与 CRLF 字节都保留，重复安装不再改动，卸载后逐字节还原。另新增 `fr.vmparams`、Miko preset、StarFG、StarCore、SSOptimizer 检测，对跳过、冲突与告警输出机器可读标记（如 `DETECTED_PRESET_NOT_EDITABLE`、`CONFLICT_*`、StarFG warning）；无法确认所有权的第三方启动配置不改写。`install.bat` / `uninstall.bat` 区分成功、已满足、跳过/警告与真实失败，保留退出码；带参数调用原样透传退出码。
- **BAT 校验**：`test.ps1` 新增 `Assert-BatCrlf`，3 个应拒绝的正样本被拒绝，3 个应放行的反例通过；两份 0.9.5 ZIP 内各 2 个 BAT 复核为无 BOM、仅 CRLF。
- **双顺序冲突守卫**：Agent 入口迁移为 `io.combatturbo.agent.CombatTurboPremain`；启动时先做所有权声明与重复注册检查，检测到另一已激活的 CT 入口或冲突占位时被动退出，不修改他人的配置。StarCore（galaxy-kernel）为**硬冲突**：与 Combat Turbo 不能同时加载，只能二选一，不要同时把 StarCore 和 Combat Turbo 的 `-javaagent` 放进启动链。3-JAR 布局下两种加载顺序不等价：StarCore-first（`-javaagent:galaxy-kernel-agent.jar` 在 CT 之前）只拒绝 Combat Turbo v0.9.5（报告 `CONFLICT_STARCORE_DETECTED`，不生效、不注入补丁），StarCore 不因该 latch 被阻止（不等于保证 StarCore 注入成功）；CT-first（CT 在 StarCore 之前）通过共享的 `io.combatturbo.agent.AgentMain` 类 latch 使两者都被 halt，双方都不会注入补丁。受支持的启动链只有一条：启动参数中只保留 Combat Turbo 自己的 `-javaagent`。
- **strict CFLH 出口复检**：在严格成员名校验的 JVM 上，Agent 启动时输出 `CflhNameVerifierProbe: strict=<true|false> java=<major> vendor=<vendor>`；对含原版点号混淆成员名的核心类（如 `String.super`）或补丁改写后引入点号成员名的输出字节，在返回前复检并拒绝（记 `SKIPPED_STRUCTURAL`，reason=`post-transform dotted member name`），避免 `ClassFormatError`，其余类仍可生效。R3 在 Temurin 25、0.98a 上做 50 秒启动冒烟：`strict=true java=25`，日志记录 19 条 `SKIPPED_STRUCTURAL`，`ClassFormatError` 0、CT ERROR 0、崩溃信号 0；早期 v0.9.5 矩阵另在 Temurin 25 与 Temurin 26 完成无基准探针的启动冒烟，Java 26 为 `strict=true java=26`、16 条 `SKIPPED_STRUCTURAL`、类加载错误 0。两次结果只覆盖启动窗口，不代表战斗中的全部补丁路径；要启用全部 35 项优化请用 Java 17 / 21 / 24。
- **可观测性与 fail-closed**：启动时输出单块 `Startup summary`、`Patch summary: applied=.. disabled=.. skipped_structural=.. failed_verify=.. required_ok=X/16` 与 `Wave 4 Dual-Lane scheduler: requested=.. certified=.. workers=.. required_ok=X/16` 机器可读行（`certified=false` 带 `reason=...` 并保持单线程）；默认开启 35 个补丁。开启 `-Dcombatturbo.ai.telemetry=true` 时同时报告目标查找预热/命中/回退与导弹候选发布/命中/回退。
- **发行配置清理**：Wave 5 的两项渲染合批 `render-sprite-batch`、`render-engine-flame-batch` 与 `campaign-pattern-cache`、`campaign-reach-economy-cache`、`campaign-fleet-broadphase` 共五项实验补丁从发行配置和游戏内面板退役；普通配置不能重新开启，只有开发诊断显式设置 `-Dcombatturbo.dev.allowRetiredExperimental=true` 后才能单独测试目标项。另移除诊断键 `telemetry.enabled` 与 `patch.method-timing.enabled`；保留 `patch.mod-profiler=false`，仅 RC8 支持。
- **双版本冒烟**：0.98.5a-RC10 的 R3 启动冒烟（Corretto 21，150.627 秒）通过：Wave4 `certified=true workers=6 required_ok=16/16`，四项 FighterAI 补丁全部 APPLIED，`SKIPPED_STRUCTURAL` 0，类加载错误 0。Attempt 1 中 `returning-race-guard` 与 `missile-squad-cache` 停在 WAITING，备份后串行重试，结果以 Attempt 2 为准，原因未作断言。0.98a-RC8 同步完成 Java 17 / 21 / 24 战斗基准与 J25 启动冒烟。
- **R3 串行基准**：10 个臂（8 个 `combat_6x` + 2 个启动冒烟）严格单进程串行，Extreme 的两对交错执行。FighterAI 默认 Route B 对关闭：`bench_stress` 单对 48.288 对 36.544 FPS（+32.14%），1% Low 26.824 对 19.919，P99 33.826 对 45.836 ms；`bench_extreme` 两对均值 20.934 对 18.946 FPS（+10.49%），其中第 1 对 18.457 对 19.377（-4.75%）、第 2 对 23.410 对 18.515（+26.44%）。关闭配置两次之间平均 FPS 19.377→18.515（-4.45%），combat_advance +0.790 ms、render +1.360 ms；测试未采集 CPU/GPU 频率计数器，只能记为测量时段与负载漂移，不能推断为硬件时钟原因或当作补丁效果。每帧模拟量并不完全一致（Extreme 关闭/Route B 均值 811.5/791.4 艘舰船，Stress 294.5/304.4），A/B 以同对内比较为主，并披露对间基线差异；Extreme 的 Route B 每帧分配增加 3.96%。以上 R3 数据属于 Fix Pass #3 构建，Fix Pass #4/#5 未重跑战斗基准。
- **回归与终审**：RC8 与 RC10 在 Corretto 21.0.13 + Zulu 17.0.10 双运行时离线矩阵通过（Fix Pass #5 回执 RC8 492 条、RC10 454 条 PASS，exit 0，`ALL TESTS PASSED (2/2 runtimes)`）。Round 6 三方独立只读终审（Dot 终审、DSH 代码与字节码、DSH 产物与文档）均给出 `PASS`，0 Blocker / 0 Major。版本号更新为 **0.9.5**。

## 0.9.4

- **Java 26 兼容性修复与防崩溃保护**：
  - 将内嵌的 OW2 ASM 从 `9.7.1` 升级至 **`9.9.1`**（支持 Java 26 / class file major 70）。
  - 重写 `Hierarchy` 类继承头解析为版本无关的纯字节流解析，彻底消除高版本 JDK（Java 25/26/27+）下因 `Unsupported class file major version` 导致的批量校验回滚。
  - 新增运行期 `CflhNameVerifierProbe` 探针与 `PatchEngine` 安全跳过保护：当 JVM（如 Java 26 HotSpot 或开启 `-Xverify:all`）对 `-javaagent` 修改后的类强制执行合法成员名校验时，自动跳过包含原版点号混淆成员名（如 `String.super`）的核心类以杜绝 `ClassFormatError` 崩溃，其余不含点号的核心类仍可安全生效；同时在日志与 `Ctrl + Shift + F7` 控制面板显示明确提示（如需启用全部 31 项优化含 6 核 AI 并行，请使用 Java 17 / 21 / 23 / 24）。
- **安装脚本提示优化**：`install.bat` 遇到错误码 `9009`（未找到 Java）或其他错误码时输出更清晰的中文排查步骤。

## 0.9.3

- **中文直白命名与一键安装/卸载向导**：
  - 模组显示名统一为「**多核无损性能优化**」（英文备选 `Starsector Multicore Optimizer`），保留原内部 `id`（`starsector_combat_turbo`）与目录名以兼容旧配置与更新。
  - 升级 `install.bat` 为双击一键启用向导，新增 `uninstall.bat` 双击一键安全卸载还原向导；带参数调用（`--dry-run` / `--install` / `--uninstall` / `--status`）时仍保持纯命令行非交互行为。
- **新增零前置游戏内快捷键控制面板（双版本兼容 `0.98a-RC8` / `0.98.5a-RC10`）**：
  - 大地图按 `Ctrl + Shift + F7` 弹出原生风格控制面板（仅使用临时脚本注册，不写入存档、零反射）：实时查看 Agent 挂载状态、生效/跳过/失败补丁统计、多核 AI 线程与熔断状态、配置来源，并支持 6 组顶层开关保存、恢复默认与一键写入诊断快照日志。
  - 界面文字自动跟随 `cjkMode` 在中英文间切换，避免纯英文客户端缺字。
- **用户配置覆盖层持久化**：控制面板保存的配置通过官方 `writeTextFileToCommon` 写入 `saves/common/combat_turbo_user.properties.data`，Agent 启动时按「内置默认 → `saves/common` 用户覆盖 → `-Dcombatturbo.*` 参数」优先级加载，覆盖更新 Mod 文件夹不丢失设置。

## 0.9.2

- 修复合规原版 BasicShipAI 并行访问战斗共享数据、无 AI 旗舰标记及动态属性首次创建时的竞态；不降低 AI 思考频率。
- 修复迷雾缓存的异常提交顺序、空网格行为，并加强迭代器字节码匹配。
- 安装器兼容类路径之后的代理、移动后的 Agent 路径与制表符注释；每次构建重置发行目录。增加双版本并发、渲染休眠及发布纯净度回归。

## 0.9.1

- **根治多核 AI 跨舰状态读取 TOCTOU 竞态**：为 `ShipwideAIFlags`（`wave4-ai-guard-ai-flags`）与 `Ship.shipTarget`（`wave4-ai-guard-ship-target`）引入按波次隔离的写前快照（Per-Wave Snapshot Isolation），彻底消除 `FighterAI.getCarrierTarget`、`N.this.super`、`L.o00000` 等跨舰连读（`hasFlag` → `getCustom` / `getShipTarget`）与航母并发修改之间的 NPE 窗口；本舰读写保持零额外阻塞、不修改类字段布局与序列化结构。
- **日志输出完善**：`TurboModPlugin` 启动自检日志同时写入游戏原生 `starsector.log`（`Global.getLogger`）与 `combat-turbo.log`，方便玩家核对生效状态。

## 0.9.0

- 同一套 Agent／Mod／安装器 JAR 支持 0.98a-RC8 与 0.98.5a-RC10；分别发布匹配启动器元数据的 ZIP。
- 运行时按游戏类加载器识别核心类结构，不依赖整包哈希。未知结构保留原字节码。
- 两版启用同一套默认补丁与双通道 6 核战斗 AI；线程准入条件不满足时回退安全通道。
- 适配 RC10 的伤害颜色下限处理和战役 Memory 延迟移除；实验性渲染与额外战役优化仍按需启用。

## 0.8.1 (2026-12-19)
- **多核战斗 AI Mod 生态兼容性升级（DualLaneGate 监听器准入细分）**：不再因为舰船或战机挂载了非 AI 阶段监听器（例如 Ship Mastery System 的 `ShipDamageTracker`、`DamageListener`、`AdvanceableListener` 等）而把全场舰船一刀切退回单核；在保持全图跨舰 `WeaponRangeModifier` / `WeaponBaseRangeModifier` 安全检查与 `ObjectRepository` 同步保护的前提下，仅对 AI 阶段可达的第三方射程监听器保守退回安全通道，同时放行原版无状态射程监听器（`BallisticRangefinder` / `EnergyBoltCoherer` / `HighScatterAmp`）。
- **消除 Mod 脚本沙箱反射告警**：重构 `TurboModPlugin` 启动状态汇报路径，移除对代理类的反射调用，避免在星际之门脚本安全管理器下产生 `SecurityException` 警告日志。
- **公开发布规范完善**：`mod_info.json` 补齐 `"utility": "true"` 标记与中文简介；随包附带 `LICENSE`、`CHANGELOG.md` 及面向玩家的中文安装、卸载与排错指南。

## 0.8.0 (2026-12-18)
- 默认启用 3 项经实机验证的无损大地图分配消除补丁（`campaign-market-fastpath`、`campaign-entity-scripts-empty-guard`、`campaign-memory-empty-guard`），45 游戏日大地图/超空间巡航内存分配降低 25%–43%。
- 实验性渲染合批（`render-sprite-batch`、`render-engine-flame-batch`）、场景化大地图优化（`campaign-reach-economy-cache`、`campaign-fleet-broadphase`、`campaign-pattern-cache`）与按 Mod 剖析器（`mod-profiler`）保留为可选开关，默认关闭。

## 0.7.1 (2026-12-18)
- Wave 4 双通道 6 核原版战斗 AI 并行调度器及全部并发守卫（`wave4-ai-*`）通过双运行时与实机 6× 大规模战斗回归验收；修复全部 P0/P1 审查项。

## 0.6.0 (2026-12-17)
- 完成 Wave 1–3 全部 15 项无损战斗热点优化（碰撞网格、战争迷雾、射程监听器快速路径、AI 威胁评估与攻击循环、部署索引、对象仓库缓存、边界三角化与颜色缓存等）。
