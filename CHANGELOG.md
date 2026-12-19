# Changelog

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
