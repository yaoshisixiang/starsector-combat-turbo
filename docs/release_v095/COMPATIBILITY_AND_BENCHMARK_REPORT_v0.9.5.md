# 多核无损性能优化（starsector-combat-turbo）v0.9.5 兼容性与基准技术报告

| 项目 | 内容 |
|---|---|
| 模组 | 多核无损性能优化（`starsector-combat-turbo`，内部 id `starsector_combat_turbo`） |
| 版本 | v0.9.5 |
| 适用游戏版本 | Starsector 0.98a-RC8（`E:\远行星号0.98.2`）、Starsector 0.98.5a-RC10（`F:\starsector-0.98.5a\game`），分别对应两个发行 ZIP |
| 报告日期 | 2026-12-20 |
| 证据目录 | `F:\agy手会话\compat-bench-v094\` |

阅读约定：本报告把证据分为四类，结论严格按证据类型限定。

- **实机**：真实启动 Starsector，运行 `bench_stress` 或 `bench_extreme` 基准战斗场景（由测试 Mod 确定性部署生成），由 `bench_agent` 采集 1000 帧。只有这一类数据能称为实测 FPS。
- **静态字节码**：读取 JAR、类清单、manifest、常量池、文档与安装脚本，不启动游戏。只能给出碰撞/风险判定，不能证明运行期兼容。
- **离线 JVM**：在 JVM 内直接执行补丁、字节码校验与安装器测试（含两个游戏原版只读 JAR 的类），不启动游戏。
- **审查**：独立只读审查者对源码、字节码、产物、文档给出结论。

v0.9.5 的最终发行包由 Fix Pass #5 重建。Fix Pass #4/#5 只做离线验证，未启动游戏、未重跑 FPS 基准；因此本报告中的实机 FPS 来自更早的 Fix Pass #3 包（R3 十臂）以及 Phase 2 / Phase 4 的回归运行，不能当作“最终包实测”。

## 1. 结论摘要

1. **发行件与最终验证**：最终两个 ZIP 为 `starsector-combat-turbo-0.9.5-0.98a.zip`（963083 字节，SHA-256 `266AE63E657637529B75BA50DB2F310915256D082081310F7920F1DA6BB0082A`）与 `starsector-combat-turbo-0.9.5-0.98.5a.zip`（963086 字节，SHA-256 `628B1060C254BD588BEED107937383A9EEC93EAF3156CFE9CB05DD1EE5BBE301`）。Fix Pass #5 离线矩阵 4/4 通过：RC8 492 行 `PASS`、RC10 454 行 `PASS`，exit 0，FAIL/FAILED_VERIFY 0/0。Round 6 三份独立终审均为 PASS（`DOT_V095_REREVIEW_R6.md` 0 Blocker / 0 Major / 0 Minor；`DSH_V095_REREVIEW_R6_CODE.md` 0 / 0 / 7 Minor；`DSH_V095_REREVIEW_R6_ARTIFACTS.md` 0 / 0 / 2 Minor）。
2. **硬冲突（静态判定，以 CT v0.9.4 为基准）**：**StarCore Engine 0.50.3**（内嵌 CT 0.9.3 全部 184 个 agent 类，安装器会删除 CT 的 `-javaagent` 行）与 **SSOptimizer Standalone 0.3.1**（自带独立启动器、Mixin 与平行 AI/碰撞/渲染替换）为 `HARD_CONFLICT`，不能与 CT 共载。v0.9.5 实测 StarCore 两种加载顺序（StarCore→CT、CT→StarCore）均输出 `CONFLICT_STARCORE_DETECTED` 并拒绝注入，CT `applied=0`。
3. **条件兼容与加载顺序**：
   - **Fast Rendering 1.0.10**：`CONDITIONAL_CONFLICT`。默认同时改写 `CombatEngine` 与 `Tesselator`；静态建议 CT 先、FR 后。实机所有 FR+CT 臂均恰好有 2 处 `SKIPPED_STRUCTURAL`（`com/fs/starfarer/combat/E/o0OO` 与 `com/fs/starfarer/util/Tesselator`，reason `incoming transformation drift`），即 `tesselator-bounds-cache` 不可用，其余补丁照常生效且 `failed_verify=0`——fail-closed 生效。
   - **Hypernova 1.9.11**：`SAFE_WITH_ORDERING`，静态建议顺序 `CT → Hypernova → Fast Rendering`，首次测试保持 `textures.lazy.enabled=false`。Phase 4 的 `v095_combo_fr_hn_ct` 实际顺序为 `HN → FR → CT`，结果 67.92 FPS（单次，与静态建议顺序不同）。
   - **StarFG 1.2.2**：`SAFE_WITH_ORDERING`，静态建议 `StarFG → CT`；不得使用 StarFG 的 sso/ssofg 模式。Phase 2 的 `starfg_098a_ct_j21` 实际顺序为 `StarFG → CT`（与建议一致）；`combo_fr_starfg_ct` 为 `CT → StarFG → FR`（与建议相反）。
   - **MixinLib 1.2.0 / PatchLib 1.1.2**：`SAFE_WITH_ORDERING`（MixinLib 仅 bridge；PatchLib 内置无补丁）。MixinLib 的非系统类加载器下 CT 正常降级：v0.9.5 实测 `APPLIED=15 / DISABLED=14 / SKIPPED_STRUCTURAL=20 / WAITING=63`，没有 Wave4 `certified=true` 行，并行 AI 不获认证。
   - **FR Resource Cache 0.6.1、VRAM Optimizer 1.0.51、Clean Sector 0.2.6、SpeedUp 1.2.2、paraFrame 1.0.0**：`SAFE_COMPLEMENTARY`。FRC 需在 FR 之前加载；VRAM Optimizer 与 Clean Sector、SpeedUp 是普通 Mod 或工具，无 `-javaagent`。
   - **Bootstrap、fd active-stats、qmr-market-throttle**：对 CT 为 `CONDITIONAL_CONFLICT`；qmr-ai-throttle 为 `SAFE_WITH_ORDERING`；qmr-base、getalpha 修复包、jbr25-args 为 `NON_MOD_TOOL`。
   - **FR_imefix 1.0.0**：静态 `SAFE_COMPLEMENTARY`（0 个 `com.fs.*` 目标），但 Phase 2 实机在 `initMods` 阶段因 `SecurityException: File access and reflection are not allowed to scripts.`（JNA `Native.getTempDir`）失败，属于运行期脚本沙箱限制，与 CT/FR 的字节码碰撞无关。
   - **GraphicsLib 1.12.4、LunaLib 2.1.0、MagicLib 1.6.3、LazyLib 3.0**：只在发布 README 的“混装目标版本”中列出，**没有**进入本轮 12 对象静态矩阵、9 项 Batch 2 矩阵或任何实机臂；本报告不对它们下兼容性结论。
   - **BoxUtil（0.98a）**：发布 README 说明其基于 OpenGL 4.3 渲染管线、不使用 `-javaagent`、不修改 `com.fs.*`，CT 不修改 `org.boxutil.*` 类；本轮没有单独的 BoxUtil 实机臂。静态矩阵仅记录 FR README 自述与 `BoxUtil >= 1.6.0` 不兼容。
4. **JDK 兼容性**：
   - 完整优化目标为 Java 17 / 21 / 23 / 24；本轮实跑覆盖 Corretto 21.0.13、Zulu 17.0.10、Temurin 24。Java 23 未在本次运行清单中单独实测。
   - Java 25 / 26 启用 strict CFLH 校验：v0.9.5 启动探针输出 `CflhNameVerifierProbe: strict=true java=25`（Temurin 25）。R3 的 `r3_j25_smoke` 出现 19 条 `SKIPPED_STRUCTURAL`，实际 `ClassFormatError=0`、CT ERROR=0、崩溃 0；Phase 4 的 `v095_ct_j25_nobench`、`v095_ct_j26_nobench` 各为 `APPLIED=18 / DISABLED=7 / SKIPPED_STRUCTURAL=16 / WAITING=32` 的启动冒烟通过。25/26 仅验证到启动层，无战斗基准，不能视为完整 31 补丁目标。
5. **性能（基准战斗场景，不是战役）**：
   - Phase 2 单次（CT v0.9.4 参考）：`base_098a_j21` 28.808 FPS、Alloc 348.203 MiB/s；`ct_j21` 35.735 FPS（+24.05%）、Alloc 66.203 MiB/s（−80.99%），1% Low 16.889→19.709，P99 55.835→46.024 ms，combat advance 19.929→13.121 ms，render 11.762→11.735 ms；`ct_fr_j21` 51.640 FPS（+79.26%）；`combo_fr_hn_ct_ordered` 54.675 FPS（+89.79%）；`combo_fr_starfg_ct` 54.514 FPS（+89.23%）。
   - Phase 4 单次（v0.9.5 回归，基线与 CT 为当轮重跑）：`v095_base_098a_j21` 28.809 FPS、`v095_ct_j21` 36.356 FPS（+26.20%）；`v095_ct_fr_j21` 65.764 FPS；`v095_combo_fr_hn_ct` 67.916 FPS；`v095_combo_fr_starfg_ct` 62.543 FPS；`v095_paraframe_ct` 47.416 FPS；`v095_combo_clean_speedup_ct` 47.423 FPS。组合臂的 agent 顺序与 Phase 2 不完全相同，且均为单次运行，不能把数字变化归因于 v0.9.5 版本（L-1、L-2）。
   - R3（Fix Pass #3 包，严格串行交错 10 臂，JDK 21）：`bench_extreme` 6× 的 off 均值为 18.946 FPS、onB（默认 Route B）20.934 FPS（名义 +10.49%），但第一对 onB −4.75%、第二对 onB +26.44%，方向不稳定；`bench_stress` 6× 的 off 36.544 FPS → on 48.288 FPS（+32.14%）。默认保留 Route B；Route A（`missileCacheMode=always`）两对均值 19.221 FPS，未显示优于 Route B。测量时段本身存在 off_1 19.377 → off_2 18.515（−4.45%）的漂移；本轮**没有采集任何 CPU/GPU 频率、温度或功耗**，不能作硬件原因推断。
6. **核心局限**：除 R3 两对交错外，所有实机数据均为单次运行；均为 1000 帧基准战斗场景；无 GPU/CPU 遥测、无真实战役 A/B、无跨硬件验证。Phase 2 的 15 个 failed 与 7 个 incomplete 中，多数是 runner/staging/flag 问题，不是 Mod 冲突结论。详见第 8 节。

## 2. v0.9.5 版本内容与最终发行件

### 2.1 版本变更要点

以下来自 `F:\agy手会话\starsector-combat-turbo\agent-mod\pack\CHANGELOG.md` 的 0.9.5 条目与发布 README：

- **安装器**：支持多行 `-classpath` / `-cp` 解析；检测 FR 的 `fr.vmparams`、Miko preset、StarFG、StarCore、SSOptimizer；对跳过、冲突、告警输出机器可读标记（`DETECTED_PRESET_NOT_EDITABLE`、`CONFLICT_*` 等）；不改写无法确认所有权的第三方启动配置。
- **双顺序冲突守卫**：Agent 入口迁移为 `io.combatturbo.agent.CombatTurboPremain`，启动时先做所有权声明与重复注册检查。StarCore（`galaxy-kernel`）为硬冲突：只应保留 CT 自己的 `-javaagent`。变更说明明确：StarCore-first 时 CT 报告 `CONFLICT_STARCORE_DETECTED`、不生效、不注入补丁，StarCore 不被该 latch 阻止（但这不等于保证 StarCore 注入成功）；CT-first 时双方共享的 `io.combatturbo.agent.AgentMain` 类 latch 使两侧均不注入补丁。
- **strict CFLH 出口复检**：启动时输出 `CflhNameVerifierProbe: strict=<true|false> java=<major> vendor=<vendor>`；对本身含点号混淆成员名的核心类或改写后引入点号成员名的输出字节，在返回前复检并拒绝（`SKIPPED_STRUCTURAL`，reason=`post-transform dotted member name`），避免 `ClassFormatError`，其余类仍可生效。
- **Track B 原版 FighterAI 优化（默认开启，`-Dcombatturbo.patch.fighter-ai=false` 可一键关闭全部四项）**：
  - `fighter-ai-target-wing-fastpath`：`FighterAI.isValidTarget` 的 `ObjectRepository.contains` O(1) 快路径，非原版仓库/分类器回退 `getList(Ship.class).contains`；`M.fighterNeedsRefit` 直接遍历 `getMembers`。
  - `fighter-ai-returning-race-guard`：`FighterAI.advance` 仅 `isLeader` 写入 lead threat/flocking，RC8 补 `getLeaderFlockingAI()` 空值保护。
  - `fighter-ai-leader-threat-snapshot`：WAVE1 按 owner 预建 2000F 舰船网格快照，WAVE2/串行/异常回退原版 `getList(Ship.class)`。
  - `fighter-ai-missile-squad-cache`：WAVE1 领队按 300F 格子查询导弹候选，WAVE2 僚机在 350F 复用门限内按自身格子矩形过滤复用；仅在 `FastGridState` 只读 AI 阶段生效。
- **可观测性与 fail-closed**：启动单块 summary；`Patch summary: applied=.. disabled=.. skipped_structural=.. failed_verify=.. required_ok=X/16`；`Wave 4 Dual-Lane scheduler: requested=.. certified=.. workers=.. required_ok=X/16`。`certified=false` 带 `reason=...` 且保持单线程运行。变更记录写明默认开启 35 个补丁。
- **退役项清理**：发行配置移除五个实验补丁：`render-sprite-batch`、`render-engine-flame-batch`、`campaign-pattern-cache`、`campaign-reach-economy-cache`、`campaign-fleet-broadphase`；普通配置不能重新开启，只有显式 `-Dcombatturbo.dev.allowRetiredExperimental=true` 的开发诊断可单独测试。同时移除诊断键 `telemetry.enabled`、`patch.method-timing.enabled`；保留 `patch.mod-profiler=false`（仅 RC8）。
- README 载明默认 35 项优化：34 项为纯 CPU / AI / 大地图逻辑，唯一的三角化缓存只缓存 CPU 顶点数组并原样回放 `GL11` 调用；AI 工作线程不接触 OpenGL；不修改 `org.boxutil.*`。0.9.5 发行配置已移除两项实验性渲染合批。v0.9.4 的 README 对这两个实验性合批项（`patch.render-sprite-batch`、`patch.render-engine-flame-batch`）给出的理由是“现代显卡驱动下收益已触及边际效应”，故保留为可选开关（`F:\agy手会话\compat-bench-v094\extracted\combat-turbo-0.9.4-0.98a\README.md:120`）；0.9.5 的 README/CHANGELOG 只写“已退役 / 从发行配置移除、仅开发诊断 `allowRetiredExperimental` 可单独测试”，R3/修复轮次没有新增退役量化数据或对比臂。本报告不补充推断。

### 2.2 最终发行件（Fix Pass #5 重建后）

来源：`DOT_V095_FIX5_SUMMARY.md`、`DSH_V095_REREVIEW_R6_ARTIFACTS.md`，并与 `F:\agy手会话\starsector-combat-turbo\release\` 目录核对一致。

| 文件 | 字节 | SHA-256 |
|---|---:|---|
| `starsector-combat-turbo-0.9.5-0.98a.zip` | 963083 | `266AE63E657637529B75BA50DB2F310915256D082081310F7920F1DA6BB0082A` |
| `starsector-combat-turbo-0.9.5-0.98.5a.zip` | 963086 | `628B1060C254BD588BEED107937383A9EEC93EAF3156CFE9CB05DD1EE5BBE301` |
| 包内 `agent/combat-turbo-agent.jar` | 929447 | `E1D07846DB453D6B1E77A062BAED61F3B8FBC8BE2854584B29587D75FD60CE31` |
| 包内 `jars/combat-turbo-mod.jar` | — | `7EECD52436EA36132AF98550B43B4CF4110719FD10B7F33B900A13AAD94CCDA6` |
| 包内 `installer/combat-turbo-installer.jar` | — | `B1110C66694172B5EC209D9F3F211BBD5822B06C0ADFFE7A9E5CF0FD9A48746E` |
| `starsector-combat-turbo-0.9.4-0.98a.zip`（未改动） | 822320 | `38FFEBF866466012976DE4A3E4EB7D5633B9AE7005E53FCA91F94C98DCACDAA1` |
| `starsector-combat-turbo-0.9.4-0.98.5a.zip`（未改动） | 822323 | `34C5C23A33D91A59F3055733F86D323DD08294BB8E9446DF98E7530DB9EA7E03` |

- 两个 0.9.5 ZIP 各含 12 个文件条目，顶层前缀为 `starsector-combat-turbo/`；三个内层 JAR 在 2 个 ZIP 与 3 个 dist 来源中哈希一致。
- **R3 实测时使用的是 Fix Pass #3 重建包**：`starsector-combat-turbo-0.9.5-0.98.5a.zip`（960997 字节，`AFAFECA107901F643E31A0F69EC02F556EC8033E616F050BBE77F8EABEBE8581`）与 `starsector-combat-turbo-0.9.5-0.98a.zip`（960994 字节，`FB547D5A976A2B248D43E0D8973CAB9E90706A6460DA4EBD66C312207E048D9A`）。Fix Pass #4/#5 后续重建导致哈希变化；最终 `GITHUB_RELEASE_v0.9.5.md` 会列出最终发布哈希（任务书说明），撰写时工作区尚未见到该文件；本报告 2.2 节哈希来自 Fix Pass #5 报告、R6 产物审查与对 `F:\agy手会话\starsector-combat-turbo\release\` 现行 ZIP 的实测，二者一致。
- Fix Pass #4/#5 的验证边界明确写明“未启动 Starsector、未重跑 R3 十臂或测量 FPS”。

## 3. 测试环境与统计口径

### 3.1 环境

| 项目 | 值 | 来源 |
|---|---|---|
| 操作系统 | Windows（盘符路径，PowerShell runner） | 各 SUMMARY 与 runner 日志 |
| 0.98a 游戏根 | `E:\远行星号0.98.2`（0.98a-RC8） | `DOT_V095_FIX3/4/5_SUMMARY.md`、隔离快照路径 |
| 0.98.5a 游戏根 | `F:\starsector-0.98.5a\game`（0.98.5a-RC10） | 同上 |
| JVM | Amazon Corretto 21.0.13；Azul Zulu 17.0.10；Eclipse Temurin 24 / 25 / 26 | 各 arm 的 `jdk_key` / `jdk_version` 字段与 R3 日志 |
| 实机基准 Mod | `bench_stress`、`bench_extreme`（`Mods` 字段） | 各 SUMMARY |
| 未记录项 | CPU 型号/频率、GPU 型号/驱动、内存、温度、功耗 | 所有测试摘要均未采集；本报告不做任何相关推断 |

### 3.2 基准协议与指标公式

- 场景：Phase 2 与 Phase 4 的 `combat_6x` 固定 `mission=bench_stress`（stress 场景；测试 Mod 日志名 `Bench Stress [id: bench_stress] [version 1.0]`）；R3 的 extreme 组为 `mission=bench_extreme`（6× 大规模战斗），stress 组为 `bench_stress`。基准任务使用 `deployMode=deterministic`、roster 180 人（`review_v095_part4_live_data.md:64`）；本报告不将这些数据视为真实战役或玩家存档战斗数据。
- 采样参数（`matrix_config.json` 的 `defaults.bench` 与各 `run_meta` 记录）：`time_mult=6.0`、`fixed_step=0.01`、warmup 5000 ms / 600 帧、采样 1000 帧、`max_seconds=150`、`hard_timeout_ms=190000`、`seed=305419896`；R3 的 8 个基准臂均记录 `frames=1000, timed_frames=998, zero_wall_frames=2`。
- 指标公式（`F:\agy手会话\compat-bench-v094\reports\forensic_part4_metrics_audit.md`，对应 `runner\parse_results.py`）：
  - Avg FPS：`len(wall_ms) * 1000 / sampling_wall_ms`（分子含全部 1000 行，含 2 条 `wall_ms=0` 记录；仅正帧时间的口径差 <0.1%）。
  - P99 帧耗时：对正值帧时间用最近秩法，秩 `ceil(0.99*n)`，下限 1。
  - 1% Low FPS：取最慢 `max(1, ceil(0.01*n))` 个正值帧时间，`1000 / 其算术平均`。
  - GC ms：`gc.log` 中 `Pause ... N ms` 的 N 求和。
  - Alloc MiB/s：`sum(alloc_bytes) / 1024^2 / (sampling_wall_ms / 1000)`。
  - 百分比差：`(value - baseline) / baseline * 100`；FPS 正值为改善，P99 / GC / Alloc 负值为改善。
- R3 的 `avg_fps` 另按 `1000 * frame_count / sampling_wall_ms` 复算，与上述口径逐臂一致；`wall_ms` 为计时帧均值（与 `avg_frame_ms` 同口径），不参与 `avg_fps`。
- AI telemetry 的 `frames=1599` 是 CT 自己的采样计数，和基准 CSV 的 1000 帧不是同一计量。

### 3.3 数据集一览

| 数据集 | 生成 / 时间（UTC） | 臂数 | 证据类型 | 入口 |
|---|---|---:|---|---|
| 静态矩阵 Batch 1 | 2026-12-19T23:18:10+08:00 | 12 对象 × 12（66 对） | 静态字节码 | `F:\agy手会话\compat-bench-v094\reports\static_collision_matrix.md` |
| 静态矩阵 Batch 2 | 2026-12-19T16:40:09Z | 9 项，9×9 互矩阵 | 静态字节码 | `F:\agy手会话\compat-bench-v094\reports\static_batch2_matrix.md` |
| Phase 2 实机矩阵（`results\`） | 2026-12-19T18:58:51Z | 50 实际 + 3 guarded | 实机（26 ok、2 smoke、15 failed、7 incomplete） | `F:\agy手会话\compat-bench-v094\results\SUMMARY.md`；取证 `reports\LIVE_BENCH_FORENSIC_REVIEW.md` |
| Phase 4 v0.9.5 回归（`results_v095\`） | 2026-12-19T22:16:21Z | 17 | 实机（9 ok、8 smoke） | `F:\agy手会话\compat-bench-v094\results_v095\SUMMARY.md` |
| v0.9.5 收尾冒烟（`results_v095_final\`） | 2026-12-20T00:38:31Z | 4 | 实机（1 ok、3 smoke） | `F:\agy手会话\compat-bench-v094\results_v095_final\SUMMARY.md` |
| Fighter R1 / R2 / R3 | 04:48Z / 06:08Z / 07:39Z | 7 / 11 / 10 | 实机；R3 为严格串行交错 | `F:\agy手会话\compat-bench-v094\results_v095_fighter*\SUMMARY.md` |
| Fix Pass #3/#4/#5 离线矩阵 | 07:09Z / 08:34Z / 09:01Z 左右 | RC8、RC10 × 2 JVM | 离线 JVM | `reports\DOT_V095_FIX3_SUMMARY.md`、`FIX4`、`FIX5` |
| Round 6 独立终审 | 2026-12-20 | 3 份 | 审查 | `reports\DOT_V095_REREVIEW_R6.md`、`reports\DSH_V095_REREVIEW_R6_CODE.md`、`reports\DSH_V095_REREVIEW_R6_ARTIFACTS.md` |

Phase 2 的静态/实测判定以 **Combat Turbo v0.9.4** 为参考；v0.9.5 的差异在第 4、5 节分别说明。

## 4. 静态兼容矩阵

### 4.1 判定等级与方法边界

- `S = SAFE_COMPLEMENTARY`：无共同字节码目标/库，可并列。
- `O = SAFE_WITH_ORDERING`：无默认目标重叠，但 agent 顺序或启动方式必须按表。
- `C = CONDITIONAL_CONFLICT`：有明确目标/机制重叠或版本不匹配，必须隔离实机验证。
- `H = HARD_CONFLICT`：禁止共载，或安装器/启动器主动互斥。
- Batch 1（12 对象 × 12，66 对）与 Batch 2（9 项）均为静态分析：解压 ZIP、读取 JAR 类清单、META-INF manifest、常量池、`javap`、README/脚本；未启动游戏，未执行任何 DLL/EXE，未修改源目录。静态重叠不等于运行期失败证据。

### 4.2 Batch 1：对 Combat Turbo v0.9.4 的判定（12 对象，含 CT 自身）

| 对象 | 判定 | 关键依据 | 顺序 / JDK / flags |
|---|---|---|---|
| Fast Rendering v1.0.10 | C | 默认修改 `CombatEngine`（Turbo FogCache vs FR Transformations）与 `Tesselator`（Turbo TessShape/TessPatch vs FR Tesselator）；默认关闭的实验性渲染合批还涉及 `Sprite`、粒子类、`GLListManager` 等；FR 自带隔离 ASM 9.1、无 Can-Retransform | **Turbo 先、FR 后**（`-javaagent:…combat-turbo-agent.jar` 再 `-javaagent:fr.jar`，放在 `fr.vmparams` classpath 之前）；JDK 21；FR 需 `--enable-preview`、`-Xmx4g -Xms4g`、多个 `--add-opens`、`-XX:-BytecodeVerificationLocal/-Remote`、`-Dcom.genir.renderer.watchdog=0`、`-Djava.library.path=native\windows`；可选 `-Dcombatturbo.ai.workers=6` |
| Hypernova Infinite Engine v1.9.11（main + optional agent） | O | 默认 agent 只改 `api/impl/campaign/procgen/MarkovNames`，可选 frame probe 改 `org/lwjgl/opengl/Display`；lazy texture hooks（默认关）改 `graphics/Object`、`TextureLoader`、`oOoO`、`BaseGameState.traverse`，CT 无这些默认目标；HN 带 37 个未重定位 ASM 类 | **Turbo → Hypernova → FR**；首次保持 `textures.lazy.enabled=false`；可选 `-Dhypernova.fontHd=false`；JDK 21；HN 文件索引/脚本缓存依赖 FR |
| StarCore Engine v0.50.3（Galaxy Kernel 0.9.3-gk.2） | **H** | 逐字节嵌入 Turbo 0.9.3 的全部 184 个 `io.combatturbo.agent` 类；还改 `combat/E/G`、`CollisionGridAPI`、`LayeredRenderer`、`CampaignGameManager$5`、`MutableStatWithTempMods` 等；安装器删除含 `combat-turbo-agent` 或 `galaxy-kernel-agent.jar` 的 `-javaagent` 行并插入自己的 agent；双方各有一套 6 核 AI 准入 | **不要共载**；StarCore 单独作为替换臂，Turbo 单独作基线；不要把 JDK 21 Turbo 与 JDK 28 StarCore 混在一臂 |
| MixinLib v1.2.0（bridge） | O（仅 bridge） | bridge 有 0 个 `com.fs` 目标；风险来自消费者 mixin（如 StarsectorParallel 与 Combat Turbo 文档冲突）；带未重定位 ASM 与 Sponge Mixin，Opcodes 最高 V25；Can-Redefine/Can-Retransform=true | **Turbo → MixinLib**，只用 bridge、不加入 StarsectorParallel；JDK 21，避免 Java 26+ |
| PatchLib v1.1.2 | O | 无内置目标/补丁；agent 只转换带注解的类；重定位 ByteBuddy 1.18.10 与内部 ASM；Can-Retransform=true | **Turbo 先、PatchLib premain 后**；自 attach 需 `-Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading`；JDK 21；用户自定义补丁可能命中任意 Turbo 类 |
| SSOptimizer Standalone v0.3.1 | **H** | 自带启动器/运行时（Java 25 必需），Mixin 覆盖 `CombatEngine`、`combat/E/G`、`Ship`/`ShipAPI`/`DynamicStats`/`MutableStat`/`StatBonus`/`ShipwideAIFlags`/`TimeoutTrackerMap`/`BasicShipAI`/`FighterAI`/`ai.AI`/`AttackAIModule`（30 个战斗 mixin）、`LayeredRenderer`、战役/存档类等；README 与 CATALOG 明确与 Turbo 互斥 | **不要共载**；SSO 单独运行（`Launch.cmd` / `ssoptimizer.standalone.launch.Main`）；不要向 SSO Launch 传 Turbo agent |
| StarFG v1.2.2（0.98a / 0.985a 包） | O | 与 Turbo 的 `com.fs` 目标无交集（StarFG `Metadata.align` 的 8 个 `com.fs` 类：SalvorsTallyIntel、LuddicPathHostileActivityFactor、CRPluginImpl、FGRaidAction、CampaignGameManager、campaign/ui/oOOO、codex2/CodexDetailPanel、ui/B/new）；但 StarFG 还转换 LWJGL/FR/Mod 类；`-Dstarfg.fast=true` 且 Java≥25 才启用那 8 个 `com.fs` 变换 | **StarFG 先、Turbo 后**；不要用 StarFG 的 sso/ssofg 模式；主测 JDK 21；LF 支持的 FR 版本为 0.9.5 / 0.9.8rc1，而本轮 FR 为 1.0.10 → FR×StarFG 属版本不匹配的条件冲突 |
| FR Resource Cache v0.6.1 | S | 27 个 `dev.frresourcecache.*` 类，0 个 `com.fs` 引用，0 个 ASM/Mixin/ByteBuddy/Javassist；无字节码变换；只在 FR 存在时才有意义 | **cache 在 FR 之前**；Turbo 可最先；不强制 Turbo 与 cache 的相对位置；JDK 21；与 FR 1.0.10 的组合无官方文档匹配 |
| VRAM Optimizer v1.0.51 | S | 无 agent、无 ASM/Mixin；只用公开 API；外部 DDSCreator.exe 预烘 BC7 DDS；mod_info `gameVersion=0.98.5a-RC3`（在 0.98a 上会有版本警告）；README 称与 FR 集成受支持 | 无 `-javaagent`；作为普通 Mod 加载；自动测试未运行 DDSCreator.exe |
| Clean Sector v0.2.6 | S | 1 个类（major 51）与 `campaign rules.csv`，只用公开战役 API；无 agent/modPlugin | 无 `-javaagent`；战役向；与 Turbo 无顺序要求；JDK 21 |
| SpeedUp v1.2.2 | S | 11 个类（major 61），无 agent、无 ASM；用 `CombatEngineAPI.getTimeMult()`、`SettingsAPI.setFloat('campaignSpeedupMult')`、CampaignInputListener；无 AI 准入 hook | 无 `-javaagent`；`timeMult` 会改变实测模拟速度与 FPS，比较时须记录热键/timeMult 状态；JDK 21 |

### 4.3 Batch 1 的 12 × 12 静态互矩阵（66 对）

缩写见 4.2；对角为自身。此表是静态判定，未经过实机确认。

| 行 \ 列 | CT | FR | HN | GK | ML | PL | SSO | SFG | FRC | VRAM | CLN | SPD |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| CT | — | C | O | H | O | O | H | O | S | S | S | S |
| FR | C | — | O | C | O | O | H | C | O | S | S | S |
| HN | O | O | — | O | S | S | H | O | S | S | S | S |
| GK | H | C | O | — | C | C | H | C | S | S | S | S |
| ML | O | O | S | C | — | O | H | O | S | S | S | S |
| PL | O | O | S | C | O | — | H | H | S | S | S | S |
| SSO | H | H | H | H | H | H | — | C | H | C | S | S |
| SFG | O | C | O | C | O | H | C | — | O | S | S | S |
| FRC | S | O | S | S | S | S | H | O | — | S | S | S |
| VRAM | S | S | S | S | S | S | C | S | S | — | S | S |
| CLN | S | S | S | S | S | S | S | S | S | S | — | S |
| SPD | S | S | S | S | S | S | S | S | S | S | S | — |

66 对的静态判定分布：`SAFE_COMPLEMENTARY=36`、`SAFE_WITH_ORDERING=13`、`CONDITIONAL_CONFLICT=8`、`HARD_CONFLICT=9`。9 个 HARD 无序对为：CT×StarCore、CT×SSOptimizer、FR×SSOptimizer、HN×SSOptimizer、StarCore×SSOptimizer、MixinLib×SSOptimizer、PatchLib×SSOptimizer、PatchLib×StarFG、SSOptimizer×FRC。对 CT 的 11 个被审计对象：H=2、C=1、O=4、S=4。负面对照：`neg-01-turbo-starcore-coload`、`neg-02-turbo-ssoptimizer-coload`、`neg-03-mixinlib-consumer-starsectorparallel`、`neg-04-starfg-patchlib` 均写明不要共载；`neg-05-fr-starfg-unverified-version` 为条件冲突。

### 4.4 Batch 2：9 项对象对 Combat Turbo v0.9.4 的判定

| 对象 | 类型 | 判定 vs CT | 关键事实 |
|---|---|---|---|
| paraFrame 1.0.0 | 被动库 Mod | **S** | 4 个库 JAR（parallel-runtime/async/core + JNA 5.14.0）；无 agent 头；0 个 `com.fs` 目标/常量池引用；无 modPlugin/hook；库本身不改变玩法/AI。实机 `b2_paraframe_ct` 与 `v095_paraframe_ct` 均 ok |
| Bootstrap v0.98a-RC8 v2026.09.04 | 安装器 + javaagent | **C** | agent 补丁 78 个类，profiles 2288 / 2293 个类条目；与 CT v0.9.4 有 8 个精确重叠类，其中默认开启的 1 个：`com/fs/starfarer/combat/systems/o00O`（Bootstrap CombatHudCounterWidthPatch vs Turbo AiThreatEvalFastloopPatch）；另有 7 个可选/默认关重叠（`com/fs/graphics/A/oo`、`Graphics/Object`、`BaseGameState`、`CampaignState`、`CombatState`、`StarfarerSettings`、`util/A/new`）；自带 4 个核心 JAR overlay 与 `ssime.dll`/`ss_dyn_font.dll` |
| FR_imefix 1.0.0 | 普通 Mod（modPlugin） | **S（仅静态）** | 0 个 `com.fs` 目标；纯 JNA user32/imm32 窗口/IME 调用；需检测到 FR 才生效。实机失败于 ScriptStore 对 JNA 反射/临时目录的限制（见 5.1） |
| fd active-stats 1.0 | javaagent 补丁 | **C** | active-stats.jar 与 CT v0.9.4 在 `CampaignEngine`/`CampaignState`/`CampaignFleetAPI`/`MutableStat*`/`Market`/`Economy`/`CommodityOnMarket`/`ContrailEngineV2`/`SmoothMovementModule`/`SmoothFacingModule` 等战役类/方法上有共享面；Can-Retransform=true；配置 `merge.entity=true` 与 qmr-ai-throttle 文档要求 `merge.entity=false` 冲突 |
| qmr-base：最终方案.md | 仅文档 | **NON_MOD_TOOL** | 无二进制、无 mod_info、无 agent/JAR；只是计划文档 |
| qmr-ai-throttle V7 7.8A4 / V8 8.4 | javaagent（战役） | **O** | 只改 `com/fs/starfarer/campaign/ai/TacticalModule`：V7 `advance$rr` skipEvery=5（默认 otherSkipEvery=3）；V8 改间隔/远距跳过参数并增加 RoundRobin/Global 等引用；不碰战斗 AI 准入；V7/V8 互斥应分别测试；要求 active-stats 在其前面 |
| qmr-market-throttle（active-stats.jar） | javaagent（战役） | **C** | 与 fd-active-stats 相同的 active-stats.jar 哈希与目标集；差异只在 `active-stats.properties`：`merge.entity=false`（qmr）/`entitymerge=false`；与 fd 为 **HARD**（同一文件名/哈希/安装目标，二选一）；推荐与 rr-agent 组合时用 qmr 版 |
| getAlpha 修复安装包 | 离线工具（EXE + patch-tool.jar） | **NON_MOD_TOOL** | 离线改 `starsector-core\fs.common_obf.jar`，备份 `.bak`；目标类 `com/fs/graphics/A/oo`（长类名）与 Turbo 的 `campaign-pattern-cache`（默认关）及 Bootstrap 渲染补丁存在类级重叠；不能作为在线 agent 臂 |
| args_0.1.1.7z（jbr25 Args/Run） | 启动器配置 | **NON_MOD_TOOL** | 仅 `Args.txt` + `Run.bat`，无 `-javaagent`；走 `..\jbr25\bin\java.exe`，带 CompactObjectHeaders、Shenandoah generational、AVX3、`-noverify` 等 JDK25 风格参数；与 Turbo 合用需手动加入 agent 并将 JDK25 视为 README 支持列表之外 |

9 项对 CT 的静态判定合计：H=0、C=3、O=1、S=2、NON_MOD_TOOL=3；9×9 非对角 72 对的判定分布为 S=38、O=4、C=28、H=2，唯一 HARD 对是 `fd-active-stats × qmr-market-throttle`（同一 `active-stats.jar` 与安装目的地）。

Batch 2 互矩阵中与本报告相关的关键对：`bootstrap × fr-imefix = C`（重复 IME 路径）、`bootstrap × fd-active-stats = C`、`bootstrap × qmr-market-throttle = C`、`fd-active-stats × qmr-market-throttle = H`、`fd-active-stats × qmr-ai-throttle = C`、`qmr-ai-throttle × qmr-market-throttle = O`（文档顺序 active-stats 先、rr 后，`merge.entity=false`）、`bootstrap × getalpha-fix = C`（同一渲染器目标类）、所有 `jbr25-args` 与其他项的 agent 集成均为 C。Batch 2 报告自己写明：最高风险对是 Bootstrap×Turbo、active-stats×Turbo、fd×qmr-market、Bootstrap×fr-imefix、getalpha×Bootstrap。

### 4.5 加载顺序与注意事项（按对象汇总）

- **FR**：`Turbo → FR`（静态首选；实机 Phase 2 同时跑了 `FR → CT` 对照臂）。FR 无 Can-Retransform，顺序会影响后加载者看到的字节码。
- **Hypernova**：`Turbo → Hypernova → FR`；首次关闭 `textures.lazy.enabled`；无 FR 时 HN 文件索引/脚本缓存被禁用。
- **StarFG**：`StarFG → Turbo`；不要用 StarFG 的 SSO 集成模式；FR 版本需匹配。
- **MixinLib**：`Turbo → MixinLib`，仅 bridge；消费者 mixin 另行审计。
- **PatchLib**：`Turbo → PatchLib` premain。
- **FRC**：`（Turbo）→ FRC → FR`。
- **StarCore / SSOptimizer**：不与 CT 共载。
- 上述顺序来自静态矩阵（v0.9.4 基准）。v0.9.5 的自动测试臂并未全部按该顺序运行（例如 `v095_combo_fr_hn_ct` 为 `HN → FR → CT`、`v095_combo_fr_starfg_ct` 为 `CT → StarFG → FR`），见 5.2。

### 4.6 未进入静态矩阵或没有实机验证的对象

- **GraphicsLib 1.12.4、LunaLib 2.1.0、MagicLib 1.6.3、LazyLib 3.0**：仅在 README“混装目标版本”中出现；无静态目标扫描，无实机臂。
- **BoxUtil**：README 有共存说明；静态矩阵只在 FR 的 notes 中提到 FR README 自述与 `BoxUtil >= 1.6.0` 不兼容；无独立静态扫描或实机臂。
- **Particle Engine、Nexerelin、Industrial.Evolution、Ship Mastery System、Quality Captains、StarLords、Tahlan Shipworks、UNGP** 等：只在 README 称为常见大型 Mod 组合目标，本轮未审计。
- **StarsectorParallel**：Bootstrap/静态报告引用的 MixinLib 消费者，与 CT 文档冲突，未实机测试。
- 批次 2 的 Bootstrap、active-stats、rr-agent 等只做了静态 + 少量启动冒烟/失败记录，未进入战斗语义验证。

## 5. 实机兼容性与回归测试

### 5.1 Phase 2：50 臂实机兼容矩阵（CT v0.9.4 参考，`results\`）

臂统计（`results\SUMMARY.md`，生成于 2026-12-19T18:58:51Z）：50 个已尝试臂中 `ok` 26、`startup_smoke_passed` 2、`failed` 15、`incomplete` 7；另有 3 个 guarded（`ssoptimizer_solo_j17`、`ssoptimizer_ct_j17`、`combo_fr_vram_hn_ct`）未运行。`LIVE_BENCH_FORENSIC_REVIEW.md` 与四份取证分报告对全部数值做了独立重算，26 个 ok 臂的指标容差 0.001 以内一致。

实机兼容结论（仅基于 ok / smoke 臂）：

| 臂 | 结果 | 解读 |
|---|---|---|
| `ct_fr_j21`、`fr_ct_j21`、`combo_fr_frcache_hn_ct`、`combo_fr_hn_ct_ordered`、`combo_fr_hn_ct_reversed`、`combo_fr_starfg_ct` | 6 臂全部 `ok` | 全部为 34 APPLIED（31 个唯一 patch）/ 7 DISABLED / 2 SKIPPED_STRUCTURAL（`o0OO` 与 `Tesselator`，`incoming transformation drift`）/ `failed_verify=0`；CT+FR 稳定少 1 个补丁。 |
| `ct_j21`、`ct_fr_j21`、`clean_sector_ct_j21`、`speedup_ct_j21`、`combo_clean_speedup_ct`、`hypernova_ct_j21`、`starfg_098a_ct_j21`、`frcache_ct_j21`、`b2_paraframe_ct` | `ok` | CT 在 0.98a 上可与这些 Mod 一起跑完 1000 帧；其中 `hypernova_ct_j21` 为 HN→CT（静态建议 CT→HN），`starfg_098a_ct_j21` 为 StarFG→CT（与静态建议一致；`combo_fr_starfg_ct` 则是 CT→StarFG→FR），`frcache_ct_j21` / `frcache_solo_j21` 因无 FR 实际为 no-op（0 requests），不是 FRC 有效对照。 |
| `starcore_ct_j21`（ok，32.215 FPS）与 `starcore_solo_j21`（ok，31.232 FPS） | 运行完成但**不得视为兼容证明** | `starcore_ct_j21` 的 `stderr.log:3/:7` 各有一份 CT 状态（双份 CT）、`:5` 报 `Galaxy Kernel status: ... 8/16 workers`；静态判 HARD。`starcore_solo_j26`（不含 CT）失败，报 `ClassFormatError: Illegal field name "while.new" ... com/fs/graphics/A/ooOOOO…`。 |
| `mixinlib_ct_j21`、`mixinlib_solo_j21` | `incomplete` | `BenchAgent` 在 MixinLib 类加载器下报 `NoClassDefFoundError: com/fs/starfarer/loading/SpecStore`（solo 亦复现）；`mixinlib_ct_j21` 的 CT 日志为 15 APPLIED / 14 DISABLED / 20 SKIPPED_STRUCTURAL / 63 WAITING，跳过原因 `system loader required` 等——CT 自身的兼容缺口，与 bench 崩溃分层。 |
| `ct_j25`、`ct_j26`、`b2_jbr25_ct` | `incomplete` / `incomplete` / `failed` | 均在 `starsector.log:20-21` 报 `ClassFormatError: Illegal method name "while.new" in class com/fs/starfarer/combat/CombatState`；CT 日志自称跳过带点类但当时未闭环；分类 A+C，指向 JDK25/26 strict CFLH 叠加类改写 agent（含 bench_agent）。`b2_jbr25_ct` 实际只测了 Temurin25 + CT，并未运行 JBR25 启动器。 |
| 6 个 0.985a 臂（`base_0985a_j21`、`ct_0985a_j21`、`patchlib_ct_j21`、`patchlib_solo_j21`、`starfg_0985a_ct_j21`、`starfg_0985a_solo_j21`） | 全部 `failed` | 0.985a 用了 0.98a 专属 title-advance 就绪标记（`bench_agent descriptors match 0.98a but not 0.985a`），75 s watchdog 0 帧；StarFG 已打印 `StarFG: state=TITLE`、PatchLib 已挂到 `TitleScreenState.processInput`、`base_0985a_j21` 日志无异常。这是探针/判据不适用（C+D），不是 Mod 兼容失败。 |
| `b2_fd_active_ct_fr`、`b2_qmr_market_ct_fr` | `startup_smoke_passed` | 只到 title advance 标记；`active-stats.log` 有真实 transform（fd: CampaignEngine 47927→47997，entityAdvance=true；qmr: 47927→48091，entityAdvance=false，merge.entity=false）；CT 分别 22 APPLIED/8 WAITING 与 24 APPLIED/6 WAITING，无战斗数据。 |
| `b2_fr_imefix_ct_fr` | `incomplete` | initMods 失败：`SecurityException: File access and reflection are not allowed to scripts.`（`starsector.log:18424`，`imefix.ImeMod$User32.<clinit>` → JNA `Native.getTempDir`）；190 s watchdog 0 帧。与 CT/FR 字节码无关。 |
| `vram_fr_ct_j21`、`vram_fr_hn_ct_j21`、`combo_fr_vram_hn_ct` | `incomplete` ×2、guarded ×1 | 前两臂缺 `mods\DDSCache`，FR `DDSIntegration` 抛 `NoSuchFileException`（`starsector.log:69/:74`）；`dds_baked=false`，DDSCreator 未运行；第 3 臂因同样原因被 guard。 |
| 4 个 rr 臂（`b2_fd_active_ct_fr_rr_v8`、`b2_qmr_market_ct_fr_rr_v7`、`b2_qmr_market_ct_fr_rr_v8`、`b2_rr_v7_ct_solo`） | `failed` | `stderr.log:2` 报 `UnsupportedClassVersionError: rr/Agent ... class file version 72.0 ... up to 65.0`（JDK 21，Java 22+ 字节码）；runner 前置 JDK 校验缺失。 |
| 3 个 Bootstrap 臂 | `failed` | `stderr.log:3` 报 `PatchException: Profile resolution for com/fs/graphics/A/D in fs.common_obf.jar expected one candidate, found 0: []`；dry-run 写明 `agent jar only, no core overwrite`，未执行 4 个核心 JAR overlay；CT 已正常 premain。 |
| `base_098a_j17`、`base_098a_j21`、`ct_j17`、`ct_j21`、`ct_j24`、`fr_solo_j21`、`hypernova_solo_j21`、`clean_sector_solo_j21`、`speedup_solo_j21`、`frcache_solo_j21`、`starfg_098a_solo_j21` | `ok` | 对照组与单 Mod 臂。FR solo 带来 2 条 FR 插件 ERROR（`LocalResourcesSubmarketPlugin` 的 `Global.getFactory()` 为 null 与 `data.scripts.world.BaseSpawnPoint`），见 `fr_solo_j21\starsector.log:18390-18391`；基线共有的 `Ship hull spec [flare]` / `[module_hightech_decor]` 缺失（`base_098a_j21:1733-1734`）属原版噪音。 |

从 Phase 2 提炼并在 v0.9.5 落地的 CT 侧缺口（`LIVE_BENCH_FORENSIC_REVIEW.md` §2.1）：

- **A1**：MixinLib 类加载器下 CT 静默降级（20 SKIPPED_STRUCTURAL / 15 APPLIED，无汇总告警，Wave4 仍打印 requested）→ v0.9.5 增加 `Patch summary` 与 `Wave 4 … certified=false reason=…`，未认证不启动并行走单线程。
- **A2**：重复/内嵌 CT 无自检，StarCore 共载出现双份 CT 状态 → v0.9.5 入口所有权/重复检查与 StarCore 检测，冲突时拒绝注入。
- **A3**：JDK 25/26 strict CFLH 防御当时只有声明（实际 `ClassFormatError`）→ v0.9.5 出口复检并回退 `SKIPPED_STRUCTURAL`，并输出 probe 行。
- **B2**：CT×FR 的 `incoming transformation drift` 跳过（`tesselator-bounds-cache`）保留 fail-closed；`parse_results.py` 旧版未统计 `SKIPPED_STRUCTURAL`，已在取证中指出。

Phase 2 数据限制（官方 L-1..L-4 披露见 5.2 节；以下两项是 Phase 2 内部顺序对照，不属于 L-1..L-4）：

- 顺序对照一：`combo_fr_hn_ct_ordered` 54.675 是 `CT→HN→FR`；反向 `combo_fr_hn_ct_reversed` 50.083 是 `FR→HN→CT`；二者差 9.2% 不能归因加载顺序（advance 差占总帧时差 93%，船数差 4.1%，CT 状态一致）。
- 顺序对照二：`ct_fr_j21` 51.640 vs `fr_ct_j21` 51.041 的 1.2% 差与 1% Low/P99 反向；advance 13.488 vs 13.489 ms 相同，帧时差 0.23 ms 中 0.203 ms 来自 render、船数差 2.4%；单次运行不可判顺序。
- 所有 Phase 2 臂为单次运行、无重复样本；各臂每帧模拟量不同（如 `ct_j21` 平均弹丸 361.8 vs base 286.3，平均舰船 289.9 vs 297.7），1–5% 的相邻臂排序在噪声/负载漂移内。
- 隔离快照只覆盖 3 个采样目标，最终快照只对应 02:54:47–02:58:27 的 4-arm 重跑窗口（整轮自 01:38:51 起），未监视 `F:\agy手会话\starsector-combat-turbo\`；不能证明三源目录整轮零改动。

### 5.2 Phase 4：v0.9.5 回归 17 臂（`results_v095\`）

臂统计（生成于 2026-12-19T22:16:21Z）：17 臂 = 9 个 `combat_6x ok` + 8 个 `startup_smoke_passed`；隔离检查 PASS。9 个战斗臂均为 JDK 21（Corretto 21），1000 帧（998 计时帧 + 2 zero-wall）。

| 臂 | 逻辑名 / 顺序 | Avg FPS | vs base | vs `v095_ct_j21` | 1% Low | P99 ms | advance ms | render ms | Alloc MiB/s | GC ms |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `v095_base_098a_j21` | 0.98a 基线 | 28.809 | — | −20.76% | 14.707 | 62.007 | 20.083 | 11.266 | 352.542 | 3.532 |
| `v095_ct_j21` | CT | 36.356 | +26.20% | — | 21.558 | 43.405 | 12.366 | 11.892 | 65.671 | 3.114 |
| `v095_ct_j17` | CT / Zulu 17 | 36.331 | +26.11% | −0.07% | 20.910 | 43.233 | 12.626 | 11.645 | 59.388 | 2.233 |
| `v095_ct_j24` | CT / Temurin 24 | 35.415 | +22.93% | −2.59% | 20.120 | 46.082 | 13.414 | 11.788 | 64.908 | 3.434 |
| `v095_ct_fr_j21` | CT → FR | 65.764 | +128.28% | +80.89% | 29.633 | 29.349 | 10.714 | 3.077 | 117.047 | 2.777 |
| `v095_combo_fr_hn_ct` | HN → FR → CT | 67.916 | +135.75% | +86.81% | 32.763 | 26.763 | 10.330 | 3.054 | 117.852 | 2.753 |
| `v095_combo_fr_starfg_ct` | CT → StarFG → FR | 62.543 | +117.09% | +72.03% | 31.242 | 29.586 | 11.039 | 3.460 | 110.826 | 2.809 |
| `v095_paraframe_ct` | CT + paraFrame | 47.416 | +64.59% | +30.42% | 25.666 | 32.687 | 10.011 | 8.565 | 87.941 | 3.302 |
| `v095_combo_clean_speedup_ct` | CT + Clean Sector + SpeedUp | 47.423 | +64.61% | +30.44% | 28.681 | 31.816 | 10.163 | 8.294 | 81.850 | 2.987 |

其余 8 个冒烟臂：

| 臂 | JDK / 内容 | 状态与关键观察 |
|---|---|---|
| `v095_base_0985a_j21` | Corretto 21 / 0.985a 干净基线 | `startup_smoke_passed`，50.7 s 窗口，0 fatal |
| `v095_base_j25_nobench` | Temurin 25 / 0.98a 基线 | 通过，50.8 s |
| `v095_ct_0985a_j21` | Corretto 21 / 0.985a + CT | 通过；CT 34 APPLIED / 7 DISABLED / 0 SKIP；Wave4 `certified=true workers=6 required_ok=16/16`；无 bench |
| `v095_ct_j25_nobench` | Temurin 25 / 0.98a + CT | 通过；probe `strict=true java=25`；18 APPLIED / 7 DISABLED / 16 SKIPPED_STRUCTURAL / 32 WAITING；无 Wave4 认证完成行 |
| `v095_ct_j26_nobench` | Temurin 26 / 0.98a + CT | 通过；probe `strict=true java=26`；18 / 7 / 16 / 32 同上 |
| `v095_mixinlib_ct_nobench` | Corretto 21 / MixinLib → CT | 通过到启动；15 APPLIED / 14 DISABLED / 20 SKIPPED_STRUCTURAL / 63 WAITING；只有 `requested` 行，无 `certified=true` |
| `v095_starcore_ct_order_a` | Corretto 21 / StarCore → CT | `startup_smoke_passed`，但 CT 输出 `CONFLICT_STARCORE_DETECTED token 'galaxy-kernel' detected via -javaagent/JVM input argument`，`applied=0 disabled=0 skipped=0 failed=0 required_ok=0/16` |
| `v095_starcore_ct_order_b` | Corretto 21 / CT → StarCore | 同上；`combat-turbo.log` 与 `stderr.log` 各有冲突行，`applied=0` |

Phase 4 的 L-1..L-4 披露（`DSH_V095_FINAL_REVIEW.md` §L-1..L-4）：

- **L-1（顺序不一致）**：`v095_combo_fr_hn_ct` 67.916 为 `HN→FR→CT`，与 Phase 2 `combo_fr_hn_ct_ordered` 54.675（`CT→HN→FR`）不是同一顺序；Phase 2 反向臂 `FR→HN→CT` 为 50.083。`+24.22%` 的差值属于不同配置相减，不能称为版本提升。发布文字只应写“本次矩阵单次实测 67.92 FPS”。
- **L-2（非交错版本对比）**：`v095_ct_fr_j21` 65.764 vs Phase 2 `ct_fr_j21` 51.640（+27.35%）为单次、非交错、相隔约 4 小时 13 分的运行；同 seed/roster 下帧 digest 首帧即分叉，平均弹丸 313.1→273.1、平均舰船 303.1→297.3，advance 与 render 同时下降；无 GPU/CPU 遥测，无法归因于 v0.9.5 补丁。
- **L-3（准入不等于实际命中）**：`Wave4Ai cert=true,w=6` 只是配置 6 线程与 16/16 准入，不是实际 worker 命中；`results_v095` 全部 AI telemetry 缺失，无固定区间 worker/Basic/Fighter 实际 hits。R3 后续补了 telemetry（见 5.4/5.5），但 Phase 4 本身仍缺。
- **L-4（覆盖不完整）**：17 臂未覆盖规格 §7.2 中若干命名臂与对照（如 `fr_solo_j21`、`fr_ct_j21`、reversed、telemetry 分离、P4.3 bench-only 与 CT+bench j25/j26、P4.2 solo/RC10 raw 对照等）；不能宣称 P4.1–P4.4 全部实机通过。原始 17 臂也不是最终二进制的 17 次回归。

### 5.3 收尾冒烟（`results_v095_final\`，4 臂）

生成于 2026-12-20T00:38:31Z；`Arms parsed: 4 (ok=1, startup_smoke_passed=3)`；隔离 PASS。

| 臂 | 模式 | JDK | 状态 | 关键结果 |
|---|---|---|---|---|
| `v095f_ct_j21` | combat_6x | corretto21 | ok | avg_fps 35.09，1% Low 19.64，P99 48.83 ms，advance 13.21 ms，render 11.59 ms，alloc 63.84 MiB/s，GC 3.36 ms；37 APPLIED / 7 DISABLED；Wave4 cert=true workers=6 16/16 |
| `v095f_ct_0985a_j21` | startup_smoke | corretto21 | 通过 | 50.694 s；34 APPLIED / 7 DISABLED / 0 SKIP；Wave4 cert=true workers=6 16/16 |
| `v095f_ct_j25_nobench` | startup_smoke | temurin25 | 通过 | 50.754 s；18 APPLIED / 7 DISABLED / 16 SKIPPED_STRUCTURAL（skipped=11）；probe `strict / Java 25` |
| `v095f_starcore_ct_order_a` | startup_smoke | corretto21 | 通过 | StarCore→CT；CT 输出 `CONFLICT_STARCORE_DETECTED token 'galaxy-kernel' detected via agent jar name`；`applied=0 … required_ok=0/16` |

说明：`SUMMARY.md` 的 Overview Notes 文本写 `starsector.log lines=24125`（`v095f_ct_0985a_j21`）与 `27661`（`v095f_ct_j25_nobench`），而 Arm details 的 `starsector.log: lines=` 字段分别写 24124 与 27660，与 `SUMMARY.json` 的 `starsector_log.line_count` 一致（后者的行计数比 Notes 文本少 1）。这是汇总脚本的计数口径差 1，不影响其他指标。

### 5.4 R3：FighterAI 严格串行交错 10 臂（`results_v095_fighter_r3\`）

#### 设计与执行

- 生成于 2026-12-20T07:39:26Z；10 臂 = 8 个 `combat_6x`（`bench_extreme` 6 个 + `bench_stress` 2 个）+ 2 个 `startup_smoke`；**严格单进程串行，0 个子代理**；隔离 PASS（Attempt 1 十臂窗口 07:15:10–07:34:46Z；Attempt 2 仅 `r3_0985a_smoke` 窗口 07:36:02–07:39:38Z，各自 `compare-before_attempt{1,2}.json` 均 `status=PASS, differences=0`；`java.exe`/`javaw.exe` 收尾 0）。
- 执行顺序（UTC）：`r3_extreme_off_1` 07:15:16 → `onB_1` 07:17:25 → `onA_1` 07:19:33 → `off_2` 07:21:41 → `onB_2` 07:23:49 → `onA_2` 07:25:39 → `stress_off` 07:27:43 → `stress_on` 07:29:05 → `j25_smoke` 07:30:12 → `0985a_smoke` Attempt 1 07:31:19 → Attempt 2 07:36:37。总启动 11 次（10 个计划臂 + 1 次 0.985a 重试）。
- 配置：全部 JDK 21（Corretto 21.0.13）“corretto21”，仅 `r3_j25_smoke` 使用 Temurin 25；`bench_extreme` 与 `bench_stress` 的 `time_mult=6.0`；8 个基准臂均带 `-Dcombatturbo.ai.telemetry=true`，两个冒烟臂不带；8 个基准臂 `frames=1000 / timed_frames=998 / zero_wall_frames=2`；`exit=0`、`reason=limit`。两个冒烟臂 `exit=-1`、`timed_out=true` 是 runner 在干净窗口结束后主动终止并判通过。
- 包版本：Fix Pass #3 重建包（哈希见 2.2）。当前玩家拿到的最终发行包为 Fix Pass #5 包；R3 的性能数字与最终包不是同一份字节码。Fix Pass #4/#5 在离线矩阵中修订了 M04/M05/M06 相关实现并重建包，均未启动游戏、未重跑 R3（见 7.3），因此本报告不对最终包的 FPS 作任何推断。

#### 十臂总览（精确到 SUMMARY.json 的未取整值）

来源：`F:\agy手会话\compat-bench-v094\results_v095_fighter_r3\SUMMARY.md` §1 与 `SUMMARY.json`。

| # | 臂 | 模式 / 参数 | JDK | 状态 | exit | avg_fps | 1% Low | P99 ms | advance ms | render ms | alloc/frame | ships mean | fighters mean | wall_ms |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | `r3_extreme_off_1` | extreme 6×，FighterAI OFF + telemetry | corretto21 | ok | 0 | 19.377 | 10.720 | 79.372 | 27.582 | 15.573 | 4216856.7 | 818.8 | 597.6 | 51.599 |
| 2 | `r3_extreme_onB_1` | extreme 6×，默认 ON（Route B）+ telemetry | corretto21 | ok | 0 | 18.457 | 9.738 | 91.933 | 28.650 | 16.786 | 4473262.8 | 785.2 | 562.8 | 54.183 |
| 3 | `r3_extreme_onA_1` | extreme 6×，ON + `missileCacheMode=always`（Route A）+ telemetry | corretto21 | ok | 0 | 18.423 | 10.519 | 84.522 | 28.078 | 17.126 | 4482308.6 | 791.2 | 568.8 | 54.281 |
| 4 | `r3_extreme_off_2` | extreme 6×，FighterAI OFF + telemetry | corretto21 | ok | 0 | 18.515 | 10.891 | 80.913 | 28.372 | 16.933 | 4405201.5 | 804.3 | 582.9 | 54.028 |
| 5 | `r3_extreme_onB_2` | extreme 6×，默认 ON（Route B）+ telemetry | corretto21 | ok | 0 | 23.410 | 14.306 | 67.202 | 23.452 | 12.593 | 4490643.2 | 797.7 | 577.0 | 42.724 |
| 6 | `r3_extreme_onA_2` | extreme 6×，ON + `missileCacheMode=always`（Route A）+ telemetry | corretto21 | ok | 0 | 20.018 | 10.895 | 77.912 | 25.936 | 15.743 | 4454423.6 | 783.9 | 562.0 | 49.963 |
| 7 | `r3_stress_off` | stress 6×，FighterAI OFF + telemetry | corretto21 | ok | 0 | 36.544 | 19.919 | 45.836 | 12.535 | 11.408 | 1901065.3 | 294.5 | 167.6 | 27.369 |
| 8 | `r3_stress_on` | stress 6×，默认 ON（Route B）+ telemetry | corretto21 | ok | 0 | 48.288 | 26.824 | 33.826 | 8.908 | 8.981 | 1841297.0 | 304.4 | 179.8 | 20.712 |
| 9 | `r3_j25_smoke` | startup_smoke 50 s，Temurin 25，无 bench | temurin25 | startup_smoke_passed | -1 | — | — | — | — | — | — | — | — | — |
| 10 | `r3_0985a_smoke` | 0.985a-RC10 startup_smoke 150 s，Corretto 21，无 bench（Attempt 2） | corretto21 | startup_smoke_passed | -1 | — | — | — | — | — | — | — | — | — |

补充（各臂原始 bench telemetry 字段）：`off_1` sampling_wall_ms 51608.0、alloc_mib/s 77.92、max_ships 837、max_projectiles 745、GC 4.29 ms；`onB_1` 54181.0 / 78.74 / 802 / 819 / 3.83 ms；`onA_1` 54279.0 / 78.75 / 804 / 769 / 4.78 ms；`off_2` 54010.0 / 77.78 / 824 / 876 / 4.03 ms；`onB_2` 42717.0 / 100.25 / 833 / 945 / 3.72 ms；`onA_2` 49956.0 / 85.04 / 821 / 785 / 4.13 ms；`stress_off` 27364.0 / 66.25 / 313 / 511 / 3.30 ms；`stress_on` 20709.0 / 84.79 / 315 / 458 / 3.03 ms。`r3_0985a_smoke` 150.6 s 窗口、GC 1.39 ms；`r3_j25_smoke` 51.011 s 窗口、GC 2.32 ms。

#### Extreme 交错均值与配对差

| 配置（两臂均值） | avg_fps | 1% Low | P99 ms | advance ms | render ms | wall_ms | Alloc MiB/s | alloc/frame | ships | fighters |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| off（臂 1,4） | 18.946 | 10.806 | 80.142 | 27.977 | 16.253 | 52.813 | 77.854 | 4311029.1 | 811.5 | 590.3 |
| onB（臂 2,5） | 20.934 | 12.022 | 79.567 | 26.051 | 14.690 | 48.453 | 89.496 | 4481953.0 | 791.4 | 569.9 |
| onA（臂 3,6） | 19.221 | 10.707 | 81.217 | 27.007 | 16.434 | 52.122 | 81.895 | 4468366.1 | 787.6 | 565.4 |

| 对比 | avg_fps 差 | 1% Low 差 | P99 差 | advance 差 | render 差 | alloc/frame 差 |
|---|---:|---:|---:|---:|---:|---:|
| onB − off（均值） | +1.988（+10.49%） | +1.216（+11.26%） | −0.575 ms（−0.72%） | −1.926 ms（−6.88%） | −1.563 ms（−9.62%） | +170923.9（+3.96%） |
| onA − off（均值） | +0.275（+1.45%） | −0.098（−0.91%） | +1.075 ms（+1.34%） | −0.970 ms（−3.47%） | +0.181 ms（+1.12%） | +157337.0（+3.65%） |
| onA − onB（均值） | −1.713（−8.18%） | −1.315（−10.94%） | +1.650 ms（+2.07%） | +0.956 ms（+3.67%） | +1.745 ms（+11.88%） | −13586.9（−0.30%） |

逐对配对：

| 对 | 对比 | avg_fps | 差值% | advance 差 | render 差 |
|---|---|---:|---:|---:|---:|
| pair1（off_1, onB_1, onA_1） | onB vs off | 19.377→18.457 | −4.75% | +1.068 ms | +1.213 ms |
| pair1 | onA vs off | 19.377→18.423 | −4.92% | +0.496 ms | +1.553 ms |
| pair1 | onA vs onB | 18.457→18.423 | −0.18% | −0.572 ms | +0.340 ms |
| pair2（off_2, onB_2, onA_2） | onB vs off | 18.515→23.410 | +26.44% | −4.920 ms | −4.340 ms |
| pair2 | onA vs off | 18.515→20.018 | +8.12% | −2.436 ms | −1.190 ms |
| pair2 | onA vs onB | 23.410→20.018 | −14.49% | +2.484 ms | +3.150 ms |

- **pair1** 的 onB/onA 均低于 off（onB −4.75%、onA −4.92%）；**pair2** 的 onB/onA 均高于 off（onB +26.44%、onA +8.12%）。两对方向相反，两对均值名义 +10.49% 不能作为稳定效应量；只有 stress 组是单对比 +32.14%。
- 配对条件是 `advance` 与 `render` 同时变化（pair1 均变差，pair2 均变好），与帧率方向一致；每臂 ships/fighters 均值不同（off 818.8/597.6 vs onB 785.2/562.8；pair2 onB 797.7/577.0 vs off 804.3/582.9），不能把帧差只归因于 FighterAI 开关。

#### Stress：on vs off（单对比）

| 配置 | avg_fps | 1% Low | P99 ms | advance ms | render ms | wall_ms | Alloc MiB/s | alloc/frame | ships | fighters |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| off | 36.544 | 19.919 | 45.836 | 12.535 | 11.408 | 27.369 | 66.255 | 1901065.3 | 294.5 | 167.6 |
| on | 48.288 | 26.824 | 33.826 | 8.908 | 8.981 | 20.712 | 84.794 | 1841296.978 | 304.4 | 179.8 |
| on − off | +11.744（+32.14%） | +6.905（+34.67%） | −12.010 ms（−26.20%） | −3.627 ms（−28.93%） | −2.427 ms（−21.27%） | −6.657 ms（−24.32%） | +18.539（+27.98%） | −59768.3（−3.14%） | +9.903（+3.36%） | +12.259（+7.32%） |

注意 on 组的 ships/fighters 均值略高（+3.36% / +7.32%），这也是不能把差值全归因于补丁的一个因素。

#### 测量期间漂移披露

- off_1 → off_2：avg_fps 19.377 → 18.515（−0.862，−4.45%）；advance 27.582 → 28.372 ms（+0.790，+2.86%）；render 15.573 → 16.933 ms（+1.360，+8.73%）。
- 事实：以上是本次测量周期内可观察到的差异/偏移。**不能据此推断 CPU/GPU 时钟或温度原因，因为本任务未采集任何频率或温度计数器**；只能如实记为“测量时段/负载漂移”。因此 A/B 判断以同一对内的 onB/onA 相对同对 off 的差值为主要观察，同时披露两对之间的 off 基线差异。

#### Route B 与 Route A

- Route B = 默认 ON（四项 FighterAI 默认 true）；Route A = ON + `missileCacheMode=always`。
- 两对均值：onB avg_fps 20.934、onA 19.221（onA−onB −8.18%）；advance 26.051 vs 27.007 ms（onA 慢 +3.67%）；render 14.690 vs 16.434 ms（onA 慢 +11.88%）。逐对条件检查：pair1 中 onA 相对 onB 仅 advance 不差（FPS 与 render 均更差）；pair2 中 FPS、advance、render 三项均更差。
- 结论（原文）：Route A 未能在两对中同时明显优于 Route B，Route B 应继续作为默认。当前发布默认也为 Route B；`missileCacheMode=always` 不是默认值。
- 观察到 Route A 的 `missileCandidateCache.published` 约为 33–34 万（onB 约 19.9 万），`vanillaFallbacks` 约 4.0–4.8 万（onB 约 18.0–18.6 万），`wave2Hits` 约 33–34 万（onB 约 19.7–19.9 万）；即 Route A 确实改变了缓存发布/回退结构，但在本组两对中未带来更好的帧率。

#### 补丁状态、安全与错误

- 4 个 FighterAI 补丁：ON 臂（`onB_1/2`、`onA_1/2`、`stress_on`、`r3_0985a_smoke`）全部 APPLIED；OFF 臂（`off_1/2`、`stress_off`）全部 DISABLED。`r3_j25_smoke` 中：`fighter-ai-target-wing-fastpath` 为 `SKIPPED_STRUCTURAL(M)`、`fighter-ai-returning-race-guard` 为 `WAITING`、`leader-threat-snapshot` 为 `SKIPPED_STRUCTURAL(ooOO); SKIPPED_STRUCTURAL(D)`、`missile-squad-cache` 为 `WAITING`。
- 五个退役补丁（`render-sprite-batch`、`render-engine-flame-batch`、`campaign-pattern-cache`、`campaign-reach-economy-cache`、`campaign-fleet-broadphase`）在 10 臂共 50 个状态全部 DISABLED、APPLIED 总数 0；没有任何臂带 `allowRetiredExperimental`。
- 10 臂 `FAILED_VERIFY` 合计 0、实际 `ClassFormatError` 0、CT ERROR 0、trip/breaker 0、starsector severe 0；每个臂有 2 条既有 vanilla `ShipHullSpreadsheetLoader` ERROR（`flare`、`module_hightech_decor` 不在 `ship_data.csv`），10 臂合计 20 条，其他 ERROR 0 条。SUMMARY 的 `error_lines=0, clean=True` 只代表已监控的 CT/崩溃模式，不代表原始 ERROR 总数为 0。
- `r3_j25_smoke`：probe 行 `CflhNameVerifierProbe: strict=true java=25 vendor=Eclipse Adoptium`；19 条 `SKIPPED_STRUCTURAL` 是 strict CFLH 对原版已有带点混淆成员名类的主动拒绝（避免 ClassFormatError），不是 WAITING 原因；无 scheduler 完成行；实际 ClassFormatError 0、CT ERROR 0、崩溃 0。
- `r3_0985a_smoke`（两次尝试）：
  - Attempt 1（备份于 `F:\agy手会话\compat-bench-v094\tmp\backup_r3_0985a_smoke_attempt1`，07:31:19–07:33:58Z，wall 150914 ms）：`startup_smoke_passed`，exit -1；补丁状态 `target-wing-fastpath=APPLIED(M)`、`returning-race-guard=WAITING`、`leader-threat-snapshot=APPLIED(Object); APPLIED(D)`、`missile-squad-cache=WAITING`；四补丁全部 APPLIED = False；Wave4 certified=true；SKIPPED_STRUCTURAL=0。原因无全局类加载轨迹、不断言。
  - Attempt 2（目录 `results_v095_fighter_r3\r3_0985a_smoke`，07:36:37–07:39:18Z，wall 150627 ms）：`startup_smoke_passed`；四补丁全部 APPLIED（`target-wing-fastpath=APPLIED(M); APPLIED(FighterAI)`、`returning-race-guard=APPLIED(FighterAI)`、`leader-threat-snapshot=APPLIED(Object); APPLIED(D)`、`missile-squad-cache=APPLIED(FighterAI)`）；`Wave4 certified=true workers=6 required_ok=16/16`；`SKIPPED_STRUCTURAL=0`；CT 状态 40 APPLIED / 7 DISABLED / 0 SKIPPED（注意 `Patch summary` 与逐条 states 不是同一计数口径，详见 SUMMARY.md）。
  - 结论：0.985a 的 CT + 4 个 FighterAI 补丁可 APPLY，但本次只有 startup smoke，没有 0.985a 的战斗基准。

### 5.5 R3 真实 AI telemetry 计数器

来源：`results_v095_fighter_r3\SUMMARY.md` §2 与各臂 `combat-turbo.log` 的 `AI parallel telemetry` 行（每基准臂 1 条，两个冒烟臂 0 条）。

| 臂 | frames | fast | safe | basicWorkerHits | fighterWorkerHits | fighterTargetLookup primes | stockHits | fallbacks | missileCandidateCache published | wave2Hits | leaderHits | vanillaFallbacks |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `r3_extreme_off_1` | 1599 | 1166871 | 772926 | 176914 | 823545 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `r3_extreme_onB_1` | 1599 | 1138146 | 775470 | 176563 | 797746 | 1 | 12586 | 0 | 199513 | 196691 | 199513 | 179957 |
| `r3_extreme_onA_1` | 1599 | 1140898 | 786459 | 175240 | 802381 | 1 | 12485 | 0 | 337822 | 339732 | 198143 | 40069 |
| `r3_extreme_off_2` | 1599 | 1137385 | 804599 | 175819 | 798941 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `r3_extreme_onB_2` | 1599 | 1144447 | 801804 | 175686 | 794630 | 1 | 13028 | 0 | 199215 | 198831 | 199215 | 185938 |
| `r3_extreme_onA_2` | 1599 | 1129321 | 765331 | 174751 | 794406 | 1 | 12674 | 0 | 334484 | 333831 | 196427 | 47926 |
| `r3_stress_off` | 1599 | 384076 | 392242 | 93079 | 232093 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `r3_stress_on` | 1599 | 417243 | 366610 | 94448 | 257035 | 1 | 3535 | 0 | 78655 | 56669 | 78655 | 63484 |

字段含义（按源码定义）：`fast` / `safe` 为两条并行通道的 item 数（`FAST_ITEMS=batch.na+batch.nb`，`SAFE_ITEMS=batch.nc`）；`basicWorkerHits`、`fighterWorkerHits` 为 `BasicShipAI` / `FighterAI` 的 `advance` 在真实 worker 线程上成功返回的次数（只计真实 worker，不计 owner 线程协助）；`fighterTargetLookup.primes` 为每个仓库实例首次用原版 `getList(repo, Ship.class)` 预热列表时记 1，`stockHits` 为走原版 `contains` 快路径的调用次数，`fallbacks` 为 stock 快路径不成立时退回反射 `getList(...).contains(...)` 的次数；`missileCandidateCache.published` 为成功发布 wing 快照的次数，`leaderHits` 为 WAVE1 领机自己查询命中快照的次数，`wave2Hits` 为 WAVE2 僚机在复用门限/几何匹配通过后命中快照的次数，`vanillaFallbacks` 为注入的 `iterator()` 未命中缓存或异常而回退原版 `getCheckIterator` 的次数。

R3 SUMMARY 的通过条件检查：`bench_extreme` 的 `fighterWorkerHits > 500000` 六臂全部 PASS（823545 / 797746 / 802381 / 798941 / 794630 / 794406）；onB/onA 的 `fighterTargetLookup.stockHits > 0` PASS（12586 / 12485 / 13028 / 12674）；`fallbacks == 0` PASS；`missileCandidateCache.published > 0` PASS（199513 / 337822 / 199215 / 334484）；`wave2Hits > 0` PASS（196691 / 339732 / 198831 / 333831）。OFF 臂的 `primes` / `stockHits` / `fallbacks` / `published` / `wave2Hits` / `leaderHits` / `vanillaFallbacks` 全为 0（`fighterWorkerHits` 与 `fast`/`safe` 仍非零，因为并行 AI 本身仍在运行），说明 FighterAI 新补丁路径在关闭时确实未启用。

注意：这些计数器是 CT 自身在战斗中的真实命中计数（R3 新加了 telemetry 开关），不同于 Phase 4 的 `Wave4Ai cert=true,w=6` 准入配置；可用它们部分回补 L-3，但仅覆盖本次 8 个基准战斗臂。

### 5.6 R3 的 0.98a 版本与测量过程中其他如实披露

- R3 隔离快照只覆盖指定目标（RC8 `vmparams`、saves 清单、RC10 `starfarer_obf.jar`），不是全部目录内容；Attempt 1/2 各自保存 before/after 与 compare，互不覆盖，两个 compare 均 `differences=0`，但“未改动”只对该覆盖范围成立。
- `SUMMARY.md` 的 Overview Notes 与 Arm details 存在汇总行数差 1（见 5.3 末注；R3 中为 `r3_0985a_smoke`：Overview 写 24125，JSON `starsector_log.line_count=24124`，details 写 24124；`r3_j25_smoke`：Overview 写 27661，JSON `line_count=27660`，details 写 27660）。
- `SUMMARY.md` 的 `starsector.log: lines=...` 行计数来自解析脚本；本报告引用 JSON 数值，避免使用 Overview 文本的 24125/27661。
- `r3_0985a_smoke` 的 `combat-turbo.log` 在 Attempt 2 显示 `APPLIED=40`，而 `Patch summary` 行给出 `applied=7`（stderr）等不同粒度；不要混用 entry 状态计数与 summary 计数。

## 6. JDK 与游戏版本兼容性

### 6.1 JDK 17 / 21 / 24

| 输入 | JDK | 场景 | 结果 |
|---|---|---|---|
| 0.98a + CT | Zulu 17（`ct_j17`） | Phase 2 combat_6x | ok，34.118 FPS（+18.43% vs base）；1% Low 18.910；P99 48.962 ms；Alloc 58.729 MiB/s；probe `not_strict / Java 17` |
| 0.98a + CT | Corretto 21（`ct_j21`） | Phase 2 combat_6x | ok，35.735 FPS（+24.05%）；probe `not_strict / Java 21` |
| 0.98a + CT | Temurin 24（`ct_j24`） | Phase 2 combat_6x | ok，35.273 FPS（+22.44%） |
| 0.98a + CT | Zulu 17（`v095_ct_j17`） | Phase 4 combat_6x | ok，36.331 FPS（+26.11% vs base；−0.07% vs `v095_ct_j21`） |
| 0.98a + CT | Corretto 21（`v095_ct_j21`） | Phase 4 combat_6x | ok，36.356 FPS（+26.20% vs base） |
| 0.98a + CT | Temurin 24（`v095_ct_j24`） | Phase 4 combat_6x | ok，35.415 FPS（+22.93% vs base） |
| 0.98a + CT | Corretto 21（`v095f_ct_j21`） | final 4-arm smoke | ok，35.09 FPS |

Java 23 在 README/CHANGELOG 的支持列表内，但本次 Phase 2/4/R3 的实机臂只覆盖 17、21、24、25、26；23 未单列实测，不能声称已在 23 上跑过。

### 6.2 JDK 25 / 26（strict CFLH）

- 机制：JVM 对 `-javaagent` 改写后的类执行严格成员名校验；原版混淆类本身带有点号成员名（如 `String.super`、`while.new`）。v0.9.5 在 `PatchEngine` 出口复检，发现带点成员名就回退原字节并记 `SKIPPED_STRUCTURAL`（reason `post-transform dotted member name`），同时在 premain 无条件输出 `CflhNameVerifierProbe: strict=<true|false> java=<major> vendor=<vendor>`。
- Phase 4 实测：
  - `v095_ct_j25_nobench`：Temurin 25，startup smoke 通过；probe `strict=true java=25`；18 APPLIED / 7 DISABLED / 16 SKIPPED_STRUCTURAL / 32 WAITING；`skipped=11` 个唯一类；无 Wave4 认证完成行。
  - `v095_ct_j26_nobench`：Temurin 26，同样通过；`strict=true java=26`；计数相同。
  - `r3_j25_smoke`（R3）：19 条 `SKIPPED_STRUCTURAL`、18 APPLIED / 7 DISABLED / 36 WAITING；实际 ClassFormatError 0、CT ERROR 0、崩溃 0；`crash_detected=false`。
- Phase 2 旧对照（v0.9.4 + bench_agent）：`ct_j25`、`ct_j26` 为 incomplete，`b2_jbr25_ct` 为 failed，均报 `ClassFormatError: Illegal method name "while.new" in class com/fs/starfarer/combat/CombatState`。取证结论为 A+C：当时 CT 的跳过防御只有声明，且 `bench_agent` 在 JDK25/26 改写 `CombatState`。v0.9.5 之后未在 25/26 上重跑带 `bench_agent` 的战斗基准；因此不能宣称 25/26 有性能数据。
- v0.9.5 的完整 31 补丁目标仍是 Java 17/21/23/24；25/26 仅作启动冒烟与结构跳过保护验证。

### 6.3 0.98a 与 0.98.5a

- v0.9.5 同一套 Agent/Mod/安装器 JAR 支持两个游戏版本，分别发布两个 ZIP；源码按游戏类加载器识别核心类结构，不依赖整包哈希，未知结构保留原字节。
- 0.98.5a 在 Phase 4 的两臂（`v095_base_0985a_j21`、`v095_ct_0985a_j21`）与 R3 的 `r3_0985a_smoke` 均只做 startup smoke：通过，CT 在 0.985a 上 34 APPLIED（Phase 4）/ 40 APPLIED（R3 Attempt 2，逐条状态计数）/ 四 FighterAI 全部 APPLIED、Wave4 cert=true workers=6 16/16；没有 0.985a 战斗基准。
- 0.98a 与 0.985a 的差异（Phase 2 当时发现的 0.985a 6 臂全失败）是探针描述符不匹配（C 类），不是 Mod 冲突；v0.9.5 排除了 bench_agent、以纯 startup smoke 验证。

## 7. v0.9.5 的 fail-closed 行为与兼容边界

### 7.1 实测行为对照

| 场景 | v0.9.5 行为 | 实测依据 |
|---|---|---|
| CT + Fast Rendering | 丢弃 `tesselator-bounds-cache`（2 处 SKIPPED_STRUCTURAL：`o0OO`、`Tesselator`，reason `incoming transformation drift`）；其余 34 APPLIED（31 唯一 patch）/7 DISABLED；`failed_verify=0` | Phase 2 六臂；Phase 4 `v095_ct_fr_j21`、`v095_combo_fr_hn_ct`、`v095_combo_fr_starfg_ct` 均 `APPLIED=34, DISABLED=7, SKIPPED_STRUCTURAL=2, WAITING=32` |
| CT 在 MixinLib / 非系统类加载器下 | 结构性跳过 `system loader required` 等 20 条；只有 `requested` 行，无 `certified=true`（并行 AI 不认证） | Phase 4 `v095_mixinlib_ct_nobench`：15 APPLIED / 14 DISABLED / 20 SKIPPED_STRUCTURAL / 63 WAITING |
| CT 与 StarCore 共载（任一顺序） | 输出 `CONFLICT_STARCORE_DETECTED`，`applied=0`、`required_ok=0/16`；不注入补丁 | Phase 4 `v095_starcore_ct_order_a/b`；`v095f_starcore_ct_order_a` |
| JDK 25/26 strict CFLH | `strict=true`；对带点成员名类/输出记 `SKIPPED_STRUCTURAL`，不产生 ClassFormatError | Phase 4 `v095_ct_j25_nobench`、`v095_ct_j26_nobench`；R3 `r3_j25_smoke` |
| 重复/内嵌 CT（StarCore 内嵌 0.9.3） | 同一冲突检测路径拒绝注入；不会有双份 CT 补丁 | Phase 4 StarCore 双臂 `applied=0`；静态 A2 问题的修复目标 |
| 正常 CT（JDK17/21/24，无 FR） | 37 APPLIED / 7 DISABLED / 0 SKIP / 32 WAITING（逐条状态）；Wave4 `certified=true workers=6 required_ok=16/16` | Phase 2 `ct_j17/21/24`；Phase 4 `v095_ct_j17/21/24`；R3 OFF/ON 臂均 certified |

### 7.2 仍然存在的边界与未验证项

- **StarCore / SSOptimizer / 其他 HARD 对**：设计上禁止共载，不是 CT 可以“修复”的兼容。
- **StarFG 的 Java 25/26 fast 模式、StarFG+FR 版本匹配**：静态与实机都未验证到受支持的组合（FR 1.0.10 不在 StarFG 文档支持集）。
- **MixinLib 消费者 mixin、PatchLib 用户自定义补丁、Bootstrap 安装 overlay 后运行、active-stats 战役语义、rr-agent V7/V8 与 active-stats 的战役组合、VRAM 预烘 DDS、getalpha 离线 core JAR 补丁、jbr25 启动器**：均未得到有效的实机兼容结论。
- **0.985a 完整战斗性能**：无数据。
- **最终发行包（Fix Pass #5）的实机 FPS**：无数据；R3 为 Fix Pass #3 包。
- README 的“混装目标版本”与 BoxUtil 共存说明是产品边界声明，不是本轮测试结论。

### 7.3 离线矩阵验证（Fix Pass #3/#4/#5）

| 轮次 | 修复摘要 | RC8（Corretto 21 + Zulu 17） | RC10（Corretto 21 + Zulu 17） | 是否启动游戏 |
|---|---|---|---|---|
| Fix Pass #3 | Round 3 M01–M08、m4/m6、遥测；重建两个发行包（即 R3 使用的 AFAFEC/FB547D 包） | exit 0，488 行 PASS，FAIL/FAILED_VERIFY 0/0 | exit 0，450 行 PASS，0/0 | 否 |
| Fix Pass #4 | M04 精确撤权、M05 离场成员身份、M06 由原调用方执行回退、三处 Minor 文档订正；重建包 | exit 0，490 行 PASS | exit 0，452 行 PASS | 否 |
| Fix Pass #5 | M06-R5：快照查询复用原调用方已保存的 owner，不再额外调用可覆写的 `Ship.getOwner()`；重建最终包 | exit 0，492 行 PASS | exit 0，454 行 PASS | 否 |

- PASS 行数是 `^PASS ` 开头的输出行数，不是独立测试函数数；每个槽位回执记录 exitCode、status、passCount、三个 JAR 哈希与时间。Fix Pass #4/#5 还包含安装器副本 `--dry-run`（原生 RC10 与真实 FR 1.0.10 原始文件副本：exit 0、原文件哈希不变、`ORIGINALS_UNCHANGED=True remaining_temp_dirs=0`；FR 跨行 `-classpath` 定位 line 67）以及 BAT 换行（CRLF 无 BOM）正反样本。
- 这些轮次说明了代码/打包验证，不说明游戏内 FPS。

## 8. 局限性与未测试项（诚信披露）

1. **没有硬件/时钟/温度/功耗数据**：所有运行只记录了游戏、JDK、Mod、帧与 GC/分配；未采集 CPU/GPU 型号、频率、占用、温度、功耗。本报告不作任何“受热降频/加速/时钟差异”解释；R3 的漂移只能记为测量时段/负载变化。
2. **样本量与统计**：Phase 2（50 臂）与 Phase 4（17 臂）为单次运行，无重复样本；R3 每个配置仅 2 次（两对），配对方向相反；未计算置信区间。微小的相邻臂差异（1–5%）不应解读为效应。
3. **基准战斗场景，不是真实战役**：所有 FPS 来自 `bench_stress` / `bench_extreme` 基准战斗（测试 Mod 确定性部署、roster 180），1000 帧采样、6× 时间倍率、固定随机种子；不是战役、超空间或真实舰队战数据。SpeedUp 的 `timeMult` 等 Mod 会改变模拟速度，比较 FPS 时须记录热键/timeMult 状态。
4. **每帧模拟量不同**：各臂的平均舰船/弹丸/战机数不同；例如 `ct_j21` 平均弹丸 361.8 vs base 286.3、平均舰船 289.9 vs 297.7；Phase 4 的 `v095_combo_fr_hn_ct` 与 `v095_base_098a_j21` 的 ships/fighters 也不完全等比。FPS 差不能全归因子系统优化。
5. **L-1..L-4**：
   - L-1：组合臂用不同 agent 顺序（Phase 2 `CT→HN→FR` 54.675 vs Phase 4 `HN→FR→CT` 67.916），不能相减当作版本提升。
   - L-2：版本对比（`v095_ct_fr_j21` 65.764 vs `ct_fr_j21` 51.640）非交错、相隔约 4 h 13 min，帧 digest 首帧即分叉，平均弹丸/舰船数不同，无 GPU/CPU 遥测。
   - L-3：Phase 4 的 `Wave4Ai cert=true,w=6` 只是配置与 16/16 准入，不是 worker 实际命中；Phase 4 缺 AI telemetry。R3 已补 8 臂真实 telemetry，但仅限 Fix Pass #3 包与基准战斗场景。
   - L-4：17 臂未覆盖规格中的全部命名臂与对照，不能宣称 P4.1–P4.4 全部实机通过。
6. **错误日志口径**：`error_lines=0, clean=True` 是已监控的 CT/崩溃模式计数，不是 `starsector.log` 原始 ERROR 总数。每个 R3 臂有 2 条既有原版 `ShipHullSpreadsheetLoader` ERROR（`flare`、`module_hightech_decor`），10 臂合计 20 条；含 FR 的臂（Phase 2 与 Phase 4）还出现 2 条 FR 插件 ERROR（`LocalResourcesSubmarketPlugin`、`data.scripts.world.BaseSpawnPoint`）。
7. **行数 off-by-one 与计数口径**：R3 的 `SUMMARY.md` Overview Notes 写 `lines=24125`（`r3_0985a_smoke`）与 `27661`（`r3_j25_smoke`），而 `SUMMARY.json` 的 `starsector_log.line_count` 为 `24124` 与 `27660`（Arm details 的行数与 JSON 一致；8 个 R3 战斗臂的实际日志行数均为 27676，无偏差；偏差只出现在 2 个冒烟臂的 Overview Notes 与 JSON `notes[0]` 文本，机制为 `run_compat_matrix.ps1:1006` 对尾随换行做 split 产生空尾段，而 `parse_results.py:143` 用 `splitlines()`）。Phase 4 部分含 FR 臂的 `combat-turbo.log` 逐条状态为 `APPLIED=34 / DISABLED=7 / SKIPPED_STRUCTURAL=2`，而 stderr 的 `Patch summary` 行为 `applied=6 disabled=7 skipped_structural=1`（逐条与按补丁聚合的计数口径不同）；`v095_mixinlib_ct_nobench` 同样同时存在逐条状态计数（15/14/20/63）与 `Patch summary`（applied=2 … required_ok=1/16）两种口径。本报告在描述“哪些类被跳过”时使用逐条状态，在引用 summary 时保留原行，不把两者混用。R3 的 `r3_j25_smoke` 也有同样区分：`combat-turbo.log` states 为 `APPLIED=18 / DISABLED=7 / SKIPPED_STRUCTURAL=19 / WAITING=36`（19 条为 12 个不同目标类、其中 3 条属四个目标补丁），stderr 的 `Patch summary` 为 `applied=7 disabled=7 skipped_structural=0 failed_verify=0 required_ok=5/16`。
8. **未覆盖/未验证**：0.985a 无战斗基准；最终包无实机 FPS；JDK 23 未实测；JDK 25/26 无战斗基准；GraphicsLib / LunaLib / MagicLib / LazyLib / BoxUtil / Particles / Nexerelin 等无静态或实机臂；Bootstrap、fd/qmr active-stats、rr-agent V7/V8、VRAM 预烘、getalpha、jbr25 无有效实机兼容结论；MixinLib 仅验证 bridge，不验证消费者；StarCore/SSOptimizer 不进行共载测试（设计禁止）。
9. **v0.9.5 修复 vs v0.9.4 性能差**：Phase 2 是 v0.9.4 基准下的运行，Phase 4 是 v0.9.5 回归，两者不是同包同顺序交错 A/B；未做“v0.9.4 vs v0.9.5”重复测量。
10. **R3 使用的包不是最终包**：R3 执行时构建包为 Fix Pass #3（哈希见 2.2）；Fix Pass #4/#5 之后仅离线验证，所以 R3 的补丁效果数据对应 Fix Pass #3 行为（后续 Fix 只修订内部实现与检查，离线矩阵通过）。

## 9. 证据索引

- 静态矩阵：`F:\agy手会话\compat-bench-v094\reports\static_collision_matrix.md`（12 对象，66 对）、`F:\agy手会话\compat-bench-v094\reports\static_batch2_matrix.md`（9 项）；原始 JSON 同目录。
- Phase 2 实机：`F:\agy手会话\compat-bench-v094\results\SUMMARY.md` / `SUMMARY.json`、`F:\agy手会话\compat-bench-v094\reports\LIVE_BENCH_FORENSIC_REVIEW.md`、四份 `forensic_part{1,2,3,4}_*.md`、`review_v095_part4_live_data.md`、`DSH_V095_FINAL_REVIEW.md`。
- Phase 4 实机：`F:\agy手会话\compat-bench-v094\results_v095\SUMMARY.md` / `SUMMARY.json`；最终 4 臂：`results_v095_final\SUMMARY.md` / `SUMMARY.json`。
- R3：`F:\agy手会话\compat-bench-v094\results_v095_fighter_r3\SUMMARY.md` / `SUMMARY.json`、`dryrun_commands.txt`、`runner_console.log`、`isolation\compare-before_attempt{1,2}.json`；更早轮次 `results_v095_fighter\`、`results_v095_fighter_r2\`。
- 离线矩阵与修复：`F:\agy手会话\compat-bench-v094\reports\DOT_V095_FIX3_SUMMARY.md`、`DOT_V095_FIX4_SUMMARY.md`、`DOT_V095_FIX5_SUMMARY.md`。
- 终审：`F:\agy手会话\compat-bench-v094\reports\DOT_V095_REREVIEW_R6.md`、`DSH_V095_REREVIEW_R6_CODE.md`、`DSH_V095_REREVIEW_R6_ARTIFACTS.md`。
- 产品文档：`F:\agy手会话\starsector-combat-turbo\agent-mod\pack\CHANGELOG.md`、`F:\agy手会话\starsector-combat-turbo\agent-mod\README.md`。
- 发行目录：`F:\agy手会话\starsector-combat-turbo\release\starsector-combat-turbo-0.9.5-0.98a.zip`、`...\starsector-combat-turbo-0.9.5-0.98.5a.zip`。
- 规格与计划：`F:\agy手会话\compat-bench-v094\reports\V095_UPGRADE_SPEC.md`。

复现入口（均为只读材料，运行前须先确认不修改 `E:\远行星号0.98.2\`、`F:\starsector-0.98.5a\game\` 与 `release\*0.9.4*.zip`）：

- 实机臂定义：`F:\agy手会话\compat-bench-v094\runner\matrix_config.json`、`v095_regression_config.json`；实际命令见各结果目录的 `dryrun_commands.txt`。
- 指标重算：`F:\agy手会话\compat-bench-v094\runner\parse_results.py` 与 `reports\forensic_part4_metrics_audit.md` 的公式。
- R3 复算：`F:\agy手会话\compat-bench-v094\results_v095_fighter_r3\SUMMARY.json` 的 `r3_audit`、`F:\agy手会话\compat-bench-v094\tmp\augment_fighter_r3_report.py`。
