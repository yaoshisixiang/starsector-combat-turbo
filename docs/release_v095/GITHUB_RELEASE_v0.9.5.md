# 多核无损性能优化 v0.9.5（starsector-combat-turbo）

适用于 **Starsector `0.98a-RC8`** 与 **`0.98.5a-RC10`** 的双版本纯引擎底层性能优化 Mod（MIT 协议）。通过 JVM `-javaagent` 在类加载阶段无损改写原版 `com.fs.*` 字节码，不改游戏数值、不降低 AI 思考频率、不修改第三方 Mod、不写入存档数据。

## 发布亮点

- **四项原版战机 AI 优化默认开启**（可用 `-Dcombatturbo.patch.fighter-ai=false` 一次关闭）：
  - `fighter-ai-target-wing-fastpath`：原版仓库/分类器目标判断走 O(1) `ObjectRepository.contains`，`M.fighterNeedsRefit` 直遍历成员列表。
  - `fighter-ai-returning-race-guard`：仅领机写入领队共享威胁/归队数据，RC8 增加空值保护。
  - `fighter-ai-leader-threat-snapshot`：WAVE1 按 owner 预建 2000F 舰船网格快照，复用原版调用方保存的 owner 局部变量（`M06-R5`），未命中/异常时保留原调用方 `ObjectRepository.getList` 回退语义（`M06`），重转换失败时撤销载体授权（`M04`）。
  - `fighter-ai-missile-squad-cache`：WAVE1 领机按 300F 格子查询导弹候选，WAVE2 僚机在 350F 覆盖门限内复用过滤。默认采用更稳妥的 **Route B**。
- **离场成员身份校验（`M05`）**：准备阶段核对原版 `ai.ship` 与 `ai.wing` 对象身份绑定。
- **通用安装器升级**：支持跨行 `-classpath` / `-cp` 解析，识别 Fast Rendering `1.0.10` 的 `fr.vmparams` / `fr.bat` 布局（第 67 行 `-classpath` 前插入，原 `-javaagent:fr.jar`、BOM 与 CRLF 完整保留）；`install.bat` / `uninstall.bat` 纯 CRLF、无 BOM，区分成功/已满足/跳过警告/失败退出码。
- **Java 25 / 26 安全跳过保护**：`CflhNameVerifierProbe` 自动识别严格成员名校验 JVM，含原版点号混淆成员名的类安全跳过（`SKIPPED_STRUCTURAL`），避免 `ClassFormatError` 崩溃；要启用全部 35 项优化（含最多 6 核并行 AI）建议使用 **Java 17 / 21 / 24**。
- **Wave 5 实验项退役**：`render-sprite-batch`、`render-engine-flame-batch`、`campaign-pattern-cache`、`campaign-reach-economy-cache`、`campaign-fleet-broadphase` 从发行配置与游戏内面板移除（仅开发诊断显式传 `-Dcombatturbo.dev.allowRetiredExperimental=true` 可单独测试）。
- **质量门禁**：双版本 × 双运行时（Corretto 21 + Zulu 17）离线回归矩阵全部通过，Round 6 三方独立只读终审（Dot GPT-6.2 + DSH 代码与字节码 + DSH 产物与文档一致性）均为 **`VERDICT: PASS`（0 Blocker / 0 Major）**。

## 下载文件与 SHA-256 校验

| 文件 | 适用版本 / 用途 | 大小（字节） | SHA-256 |
|---|---|---:|---|
| `starsector-combat-turbo-0.9.5-0.98a.zip` | Starsector `0.98a-RC8` 本体包 | 969,017 | `362AA6B21A54844F7EBDF1384D92F687630EEEAFCABC4C2BECC808A49D90BA84` |
| `starsector-combat-turbo-0.9.5-0.98.5a.zip` | Starsector `0.98.5a-RC10` 本体包 | 969,020 | `08AFF4D4763B0BD8A95C8DC9201A01085D374A90EAE9FD366A97A078F47C4F99` |
| `多核无损性能优化-v0.9.5-完整说明与实测报告.zip` | 配套说明、更新日志与完整兼容性/实测报告 | 51,321 | `6C25D5F7A33D7BDC92113B75EC0D58975D9250B723542396AF2718A84235C424` |

两个本体包内含相同的三个 JAR（仅 `mod_info.json` 的 `gameVersion` 不同）：

| 内嵌 JAR | SHA-256 |
|---|---|
| `agent/combat-turbo-agent.jar` | `E1D07846DB453D6B1E77A062BAED61F3B8FBC8BE2854584B29587D75FD60CE31` |
| `jars/combat-turbo-mod.jar` | `7EECD52436EA36132AF98550B43B4CF4110719FD10B7F33B900A13AAD94CCDA6` |
| `installer/combat-turbo-installer.jar` | `B1110C66694172B5EC209D9F3F211BBD5822B06C0ADFFE7A9E5CF0FD9A48746E` |

## 实测性能摘要（`0.98a-RC8`，Corretto 21，6 倍速）

### 常见优化组合对照（Phase 2，`v0.9.4` 参考基线）

| 配置 | 平均 FPS | 相对原版 | 内存分配（MiB/s） |
|---|---:|---:|---:|
| 原版 `0.98a-RC8` + Java 21 | 28.81 | 基准 | 348.20 |
| 单装本 Mod | 35.73 | +24.0% | 66.20（-81.0%） |
| 本 Mod + Fast Rendering 1.0.10 | 51.64 | +79.3% | 92.58 |
| 本 Mod + Fast Rendering + Hypernova（正确顺序） | 54.67 | +89.8% | 97.39 |
| 本 Mod + Fast Rendering + StarFG | 54.51 | +89.2% | — |

### 战机 AI 优化 R3 交错实测（Fix Pass #3 构建）

| 场景 | 关闭 | Route B（默认） | Route A | 备注 |
|---|---:|---:|---:|---|
| 常规高压（`bench_stress`） | 36.544 FPS（推进 12.535 ms / 渲染 11.408 ms） | **48.288 FPS**（推进 8.908 ms / 渲染 8.981 ms） | — | 单对实测（+32.14%） |
| 极端混战第 1 对（`bench_extreme`） | 19.377 FPS | 18.457 FPS | 18.423 FPS | — |
| 极端混战第 2 对（`bench_extreme`） | 18.515 FPS | 23.410 FPS | 20.018 FPS | 两对均值：B 20.934 vs 关 18.946 vs A 19.221 |

说明：极端混战两次关闭基线出现 19.377 → 18.515 FPS（-4.45%）的测量时段漂移（未采集 CPU/GPU 频率计数器，不推断为硬件时钟原因）。Route A 未能在两对中均优于 Route B，因此默认保持 Route B。以上 R3 数据来自 Fix Pass #3 构建，Fix Pass #4/#5 与本次文档重打包未重跑战斗 FPS 基准。

## 兼容性提醒

- **硬冲突**：与 StarCore（`galaxy-kernel`）只能二选一，不可同时加载；也不要与 StarsectorParallel、SSOptimizer 同时启用。
- **常见搭配**：Fast Rendering 1.0.10 可自动识别启动配置（`tesselator-bounds-cache` 安全跳过，其余补丁照常生效）；与 Hypernova 同开建议顺序为 **本 Mod → Hypernova → Fast Rendering**。
- **Java 版本**：推荐 Java 17 / 21 / 24 获得完整 35 项优化；Java 25 / 26 启动冒烟下自动安全跳过不兼容类（无崩溃）。
- **双版本冒烟**：`0.98.5a-RC10` 通过启动冒烟（Wave4 `certified=true workers=6 required_ok=16/16`，四项战机 AI 补丁全部 `APPLIED`）；`0.98.5a` 未做战斗 FPS 基准。

## 安装与安全移除

1. 下载对应游戏版本的本体 ZIP，解压 `starsector-combat-turbo` 文件夹至 `<游戏根目录>/mods/`（勿改名、勿多套一层）。
2. Windows 双击 `mods\starsector-combat-turbo\install.bat`（Linux/macOS 运行 `sh install.sh --install`），再在启动器中勾选「多核无损性能优化」。
3. **存档中途加入**：不写入存档数据，装好并启用后直接读取原有存档即可。
4. **安全移除**：先退出游戏 → 双击 `uninstall.bat`（看到 `[还原成功]` 且退出码 0）→ 再到启动器取消勾选并删除文件夹。存档不受影响。
5. 大地图按 `Ctrl + Shift + F7` 可打开零前置游戏内控制面板。

详细兼容性矩阵、原始数据与排错指南请下载随附的 `多核无损性能优化-v0.9.5-完整说明与实测报告.zip`。
