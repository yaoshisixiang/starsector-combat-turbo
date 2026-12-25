# Starsector Combat Turbo v1.0.0 — Official Release Integration, Verification & Dual-Target Packaging Report

- **Timestamp (UTC)**: `2026-12-25T12:32Z`
- **Handoff Executed**: W2 `seq=145` (`v100_official_release_apply_verify_package`, `v100_merged_ops.json` Drive ID `1ykm5ujQ4WDtO71_HBFSxGPv4hY0ScUfr`)
- **Worktree**: `F:\agy手会话\starsector-combat-turbo\.agy-worktrees\v097_singlethread` (branch `agy/v097_singlethread`)
- **Overall Verdict**: **ALL GATES, UNIT TESTS, LIVE SMOKE, DRY-RUN TUNER, AND DUAL-TARGET PACKAGING 100% PASS**

---

## 1. Ops Integration & Hygiene Audit (44/44 Applied)

- Downloaded `v100_merged_ops.json` (`204,696` bytes, `44` ops) from W2 Drive `bus-media` and applied all 44 ops (Track 1 HardwareTuner + `tune.bat`, Track 2 Non-Blacklist Mechanism Attribution, Track 3 Pure-API Ship Thumbnail Inspector + Safe In-Memory Suppression + v1.0.0 docs/metadata).
- **2 minor host-side adjustments resolved cleanly**:
  1. `PremainCases.java:239`: resolved pre-existing assertion message mismatch (`0.9.6` -> `1.0.0` alongside `"Startup summary: Combat Turbo 1.0.0 java="`).
  2. `HardwareTunerTests.java` (test harness only, zero change to production JARs): added Windows `.cmd` mock Java support (`-Dcombatturbo.tune.javaBin=...`) and explicit UTF-8 child JVM output flags (`-Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8`) so all 12 cases run cross-platform on Chinese Windows (GBK default console) as well as Linux.
- **Hygiene & Immutability Audits**:
  - `google.com/url` mangling scan: `0` matches across entire worktree.
  - `RENDER_DIR_MODIFIED_COUNT`: `0` (`render/` untouched).
  - `.bat` CRLF & BOM check: `install.bat` (`3,451 B`), `uninstall.bat` (`3,750 B`), `tune.bat` (`3,563 B`) -> **100% pure CRLF, zero UTF-8 BOM**.

---

## 2. Dual-Version Offline Gate Matrix (RC8 + RC10) & 3-JAR SHA-256 Parity

Executed strictly serially with `PRE_JVM_COUNT=0` and `POST_JVM_COUNT=0` (note: an initial RC10 run hit transient OS jitter on `GridBench multi`; clean re-run passed 100%).

| Matrix Slot | Game Root | Runtimes Verified | Status | Pass Count | W060AUDIT (`maxMajor<=61`) | DualReleaseMatrix / Key Gates |
|---|---|---|---|---|---|---|
| `rc8` | `E:\远行星号0.98.2` (`0.98a-RC8`) | Corretto 21.0.13 + Zulu 17.0.10 | `ALL TESTS PASSED (2/2 runtimes)` | `677` | `agent=532 (143 shaded) maxMajor=61 PASS`, `mod=21 maxMajor=61`, `installer=23 maxMajor=61` | `PASS MATRIX RC8 defaults=47 carrier-checks=58`, `ModUiPrefsTest PASS`, `PremainCases CT 1.0.0 PASS`, `GeomScalarFastpathTests PASS` |
| `rc10` | `F:\starsector-0.98.5a\game` (`0.98.5a-RC10`) | Corretto 21.0.13 + Zulu 17.0.10 | `ALL TESTS PASSED (2/2 runtimes)` | `669` | `agent=532 (143 shaded) maxMajor=61 PASS`, `mod=21 maxMajor=61`, `installer=23 maxMajor=61` | `PASS MATRIX RC10 defaults=47 carrier-checks=58`, `ModUiPrefsTest PASS`, `PremainCases CT 1.0.0 PASS`, `GeomScalarFastpathTests PASS` |

- `W094AUDIT`: `versions agree (1.0.0); utility=true; LICENSE+CHANGELOG present; retired/dead config keys absent; 47 default-on verified; 4 opt-ins default off (mod-profiler, wave4-ai-deferred-system-ai, render-contrail-cull, render-shaderlib-cache); stale user keys ignored; overrides verified`
- **3-JAR SHA-256 Parity (`rc8 == rc10 == default dist`: 100% IDENTICAL)**:
  - `agent/combat-turbo-agent.jar`: `52CDE796E883D56303B93947DF005A26FCFD871397AB428DA76E5FC2040B8C9E`
  - `jars/combat-turbo-mod.jar`: `4C60AF9650D7EED1D738D8F3963D4B7ABF7BF5959A7669B1E64CF670909FC8D6`
  - `installer/combat-turbo-installer.jar`: `9810F52F34ED20AA3CFD6F32DFB5069B125C125B438629A4983132F6C7C411D4`

---

## 3. HardwareTuner Unit Suite & Isolated `--tune --dry-run` Verification

- **`fixture.HardwareTunerTests`**: **`PASS HardwareTunerTests: 12/12 cases passed`** (all 4 RAM tiers, manual `-Xmx` preservation + 12288m cap, Java 17 Shenandoah & G1GC fallback, Java 8 bilingual warning guard, live dry-run failure guard, idempotency, `--install -> --tune -> --uninstall` exact byte restoration, `--untune` exact restoration).
- **Isolated `--tune --dry-run` on Temp Copy of Real `E:\远行星号0.98.2\vmparams`** (two checks, zero touch to `E:\`):
  - Without consumer: `SKIP argfile without proven consumer: vmparams` (fail-closed guard verified), SHA-256 unchanged.
  - With proven `starsector.exe` consumer:
    ```
    NATIVE_CONSUMER starsector.exe -> vmparams (cwd starsector-core)
      [TUNE] vmparams: RAM=31557MB -> Heap=10240m Stack=4m Java=21 GC=-XX:+UseZGC -XX:+ZGenerational -XX:+AlwaysPreTouch -XX:+DisableExplicitGC
    vmparams 1/1 launch line(s) currently installed -> would change
      plan: insert '-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar' before -classpath at line 1
    ```
  - Verified byte-for-byte unchanged (`sha256=8F8D4E7375542ADD352A2D319C485316901489C84D62585C4EBE9AEC8A5B8805`).

---

## 4. Temurin Java 24 Solo Live Verification (`bench_stress`, ShenandoahGC)

- **Arm**: `J24_v100_official_def` (`Temurin 24.0.2+12`, `-XX:+UseShenandoahGC`, `bench_stress` 6×, default 47-ON out of the box).
- **Result**: `status=ok`, `exit=0`, `frames=1000/1000`, `wall=49899 ms`, `startup=6573 ms`.
- **Performance**: **`Avg FPS = 48.35`**, **`1% Low FPS = 29.20`**, **`P99 = 32.00 ms`**, `median = 20.25 ms`, `adv = 8.32 ms`, `rnd = 9.69 ms`, `GC = 2.30 ms` (24 pauses, max `0.20 ms`), `Alloc = 59.47 MiB/s`.
- **Zero-Error & Mechanism Proof**:
  - `Startup summary: Combat Turbo 1.0.0 java=24 vendor=Eclipse Adoptium | co-loaded agents=[bench_agent.jar] mods=[bench_stress] clues=[]`
  - `combat-turbo.log`: `APPLIED=58`, `DISABLED=5`, `skipped=0`, `failed_verify=0`.
  - `Wave 4 Dual-Lane scheduler: requested=true certified=true workers=6 required_ok=17/17`, `fast=467,555`, `basicWorkerHits=139,930`, `fighterWorkerHits=254,499`.
  - `starsector.log`: `lines=27669`, `error_lines=0`, `crash_signals=0`, `clean=True`, `class_errors_total=0` (`SS_ERR=0`).
  - **Isolation check**: `PASS` (source `vmparams`, `saves`, `starfarer_obf.jar` SHA-256 unchanged).

---

## 5. Official v1.0.0 Dual-Target Release Packaging & Root Immutability Audit

Executed `package-release.ps1` strictly inside `F:\agy手会话\starsector-combat-turbo\.agy-worktrees\v097_singlethread\agent-mod`:
- All 3 matrix JARs (`rc8`, `rc10`) and default `dist` verified byte-for-byte identical.
- Output directory: `F:\agy手会话\starsector-combat-turbo\.agy-worktrees\v097_singlethread\release\`

| Artifact | Size (bytes) | Entries | `tune.bat` Present | SHA-256 |
|---|---:|---:|---|---|
| `starsector-combat-turbo-1.0.0-0.98.5a.zip` (pre-addendum) | `1,302,045` | `13` | `True` | `729414A2A3D9F566D7F0CB7151528D8C5FDD91FF9036678C3688E3C5C7F585BE` |
| `starsector-combat-turbo-1.0.0-0.98a.zip` (pre-addendum) | `1,302,042` | `13` | `True` | `E3CA683050A4342BAB979A65C1E80BE1806E1681332BBC9B9776F8A42E2C768B` |
| **`starsector-combat-turbo-1.0.0-0.98.5a.zip` (FINAL)** | **`1,302,761`** | **`13`** | **`True`** | **`B99E6DD70DD32219810F4E58DB4834D1137859767389D54F7F05B9C84FE69154`** |
| **`starsector-combat-turbo-1.0.0-0.98a.zip` (FINAL)** | **`1,302,758`** | **`13`** | **`True`** | **`8F147DC9D47473BD61C71AC441B18024E35FB66A2FD7D8E9A06082D4D5092DE3`** |

### Root Repo & Frozen v0.9.6 Integrity Verification
- Root `F:\agy手会话\starsector-combat-turbo`: `branch=main`, `HEAD=b74e0b1`, `git status --porcelain` = `0` lines (100% clean).
- Root `release\` v1.0.0 count: `0` (strictly isolated in worktree).
- Root `release\starsector-combat-turbo-0.9.6-0.98.5a.zip`: `AC4897E8DA09A8D571A9B6CD8159BBFA064036993AD68C5A673B7FF0E8FA79BA` (**UNTOUCHED**).
- Root `release\starsector-combat-turbo-0.9.6-0.98a.zip`: `035DF4EA75F8B6AC874772740385CECC0BDFA398AFB639C23AF93A2319ACDE60` (**UNTOUCHED**).
- Host JVM state: `POST_JVM_COUNT=0`.

---

## 6. Addendum (`seq=146`): Normal ~300–400 Ship 36-Mod 6× Uncapped Benchmark & Final Repackage

- **Disposable Mission Mod**: `F:\agy手会话\compat-bench-v094\mods_custom\bench_normal_36mod` (cloned from `bench_extreme_modded` which remained 100% untouched; scaled to 75 primary hulls/side + 57 wings/side, plus mod `data/config/settings.json` forcing `{"fps": 10000, "vsync": false}`).
- **Config / Results**: `runner\v100_normal_300_400_bench_config.json` -> `results_v100_normal_300_400_bench\` (`N1_ct_fr_normal_6x_uncapped`, 36-Mod + CT v1.0.0 47-ON + FastRendering `fr -> ct`, Corretto 21.0.13, `8G/8G` GenZGC, `time_mult=6`, `fps_cap=10000`, `uncap_fps=true`, `vsync=false`, 600 warmup + 1000 sample frames).

### Scale Curve Across Identical 36-Mod + CT v1.0.0 + FR Stack (6× Speed, Uncapped FPS)

| Battlefield Scale | Avg Ships (Min–Max) | Avg Fighters | Avg Proj | Avg FPS | 1% Low FPS | Median ms | P99 ms | CPU Logic (`adv_ms`) | Render (`rnd_ms`) | Alloc / Frame | Alloc MiB/s | GC Total | CT Errors |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **Mid-Scale (~233 ships)** *(cap-removal proof, peak `61.92 FPS`)* | `232.8` (`210–277`) | `100.9` | `507.2` | **`44.85`** | **`29.75`** | `21.98` | `28.71` | `13.28 ms` | `7.24 ms` | `2.38 MiB` | `106.68` | `0.63 ms` | `0` |
| **Normal Large Fleet (~341 ships, target 300–400)** | **`340.9` (`306–384`)** | **`164.3`** | **`746.3`** | **`28.77`** | **`15.06`** | **`34.83`** | **`60.04`** | **`21.32 ms`** | **`11.22 ms`** | **`3.69 MiB`** | **`106.23`** | **`0.68 ms`** | **`0`** |
| **Extreme Stress (~894 ships, G4 2× mirrored)** | `893.6` (`879–953`) | `484.8` | `1001.8` | `12.08` | `7.71` | — | `124.25` | `60.33 ms` | `18.11 ms` | `7.19 MiB` | `~86.9` | `0.78 ms` | `0` |

- **Normal ~341-Ship Verification**: `Startup summary: Combat Turbo 1.0.0`, `Wave 4 Dual-Lane scheduler: requested=true certified=true workers=6 required_ok=17/17`, `APPLIED=55, DISABLED=5, skipped=2 (FR Tesselator handoff), failed_verify=0, ct_errors=0, crash_signals=0`, `% frames >= 30 FPS = 43.7%`, `% frames >= 24 FPS = 86.6%`, `ISOLATION CHECK: PASS`, `POST_JVM_COUNT=0`. Note `6×` speed runs 6× simulation steps per wall-clock second (`28.77 FPS @ 6× ≈ 172.6` equivalent 1× sim ticks/sec).
- **Doc Fold & Repackage Verification**: Folded into `agent-mod/README.md` & `agent-mod/pack/CHANGELOG.md` -> re-ran `build.ps1` + `Wave3DistAudit` (`W060AUDIT maxMajor=61 PASS`, `W094AUDIT 1.0.0 47 default-on PASS`) + verified 3-JAR SHA-256 parity (`rc8 == rc10 == dist`, unchanged!) + deleted ONLY worktree-local `release\starsector-combat-turbo-1.0.0-*.zip` + ran `package-release.ps1` -> both fresh 13-entry ZIPs verified with `tune.bat`, updated `README.md`, and updated `CHANGELOG.md`.

---

## 7. Ready-to-Paste Mod Release Page Markdown Block (v1.0.0)

```markdown
# 多核无损性能优化 v1.0.0（Starsector Combat Turbo）

> 适用于《远行星号》**0.98a-RC8** 与 **0.98.5a-RC10**｜支持 **Java 17 / 21 / 24**｜`utility: true` 可安全中途加入/卸载老存档｜**零玩法数值改动、零 AI 降频、零修改第三方 Mod 文件**

## v1.0.0 核心亮点

1. **47 项默认开启的无损底层优化**：Wave 1–3 战斗核心零分配热路径 + Wave 4 双通道 **6 核原版战斗 AI 并行调度器** + 4 项战机 AI 加速 + 3 项大地图分配消除 + Wave 5 单线程标量几何快径，CPU 逻辑与内存分配双双大幅下降。
2. **游戏内 `Ctrl + Shift + F7` 舰船多核图鉴与双层安全禁刷**（零前置，不依赖 LunaLib，不写入存档）：
   - 自动扫描全部 Mod 舰船，按真实运行机制（无黑名单）展示缩略图与 `🟢 多核并行 / 🟡 单核加速 / 🔴 异常船` 分类（80 条/页分页）。
   - 支持**100% 零改文件的可逆内存禁刷**（原版、剧情、玩家舰队与特殊标签船受硬保护），`🔴` 异常船直接禁刷，`🟡` 单核船经风险二次确认解锁；仅在检测到冲突或异常船时弹出一次提示，正常游玩 100% 静默。
3. **随包附带一键深度性能调优脚本 `tune.bat`**：自动按物理内存分档堆大小（4G–10G + `-Xss4m`）、按实际游戏 JRE 匹配分代 ZGC（Java 21+）或 Shenandoah（Java 17）、落盘前自动 5 秒实机防崩预检并绑定高性能独显，支持 `uninstall.bat` 字节级一键还原。

## 实机基准测试（36 个热门大型 Mod，Corretto 21.0.13 + 8G 分代 ZGC，6 倍速）

### 1) 极限 880+ 舰同场 2×2 正交对照（同种子镜像 2 轮均值）

| 测试组合 | 平均 FPS | 较纯原版提升 | 1% Low FPS | P99 帧时 | CPU 逻辑 (`adv_ms`) | 渲染 (`rnd_ms`) | 每帧内存分配 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 纯 36-Mod 基线 | 6.18 | — | 4.22 | 221.42 ms | 95.57 ms | 55.11 ms | 81.78 MiB |
| 36-Mod + **仅本 Mod (CT)** | **8.41** | **+36.0%** | **6.09 (+44.3%)** | **154.29 ms** | **59.10 ms (-38.2%)** | 49.19 ms (-10.7%) | **7.62 MiB (-90.7%)** |
| 36-Mod + **仅 FastRendering** | 8.75 | +41.5% | 5.44 (+28.9%) | 172.74 ms | 92.29 ms (-3.4%) | **17.94 ms (-67.4%)** | 83.93 MiB (+2.6%) |
| 36-Mod + **CT + FR 双开（推荐）** | **12.08** | **+95.4% (~2.0×)** | **7.71 (+82.7%)** | **124.25 ms (-43.9%)** | **60.33 ms (-36.9%)** | **18.11 ms (-67.1%)** | **7.19 MiB (-91.2%)** |

### 2) 日常常规规模团战实测（36-Mod + CT + FR、6 倍速、关闭帧率上限 `vsync=false / fps=10000`）

- **日常大型会战（平均 340.9 舰同场，全程 306–384 舰，含 164.3 战机 / 746.3 弹丸）**：实测 **`28.77 FPS`**（1% Low **`15.06 FPS`**，中位 `34.83 ms`，P99 `60.04 ms`，逻辑 `21.32 ms`，渲染 `11.22 ms`，每帧分配仅 **`3.69 MiB`**，GC 总停顿 `0.68 ms`，0 报错）。
- **中等规模团战（平均 232.8 舰同场，6 倍速无上限）**：实测 **`44.85 FPS`**（1% Low **`29.75 FPS`**，P99 `28.71 ms`，峰值 `61.92 FPS`）。
- **AI Tweaks 玩家提示**：在 LunaSettings 开启 `aitweaks_use_vanilla_ai = true` 后，36-Mod + CT + FR 从 `8.02 FPS` 飙升至 **`12.43 FPS`（+55.0%）**；单人压测从 `20.63 FPS` 升至 **`33.34 FPS`（+61.6%）**。

## 第三方优化 Mod 兼容结论（11 项实机验证）

- **强强联合（推荐双开）**：`FastRendering`（GPU 渲染 + CPU 逻辑正交叠加，接近 2× 提升）。
- **完全兼容（6 核满血、零报错）**：`HyperNova`、`FR Resource Cache`、`StarFG 1.2.2`、`SpeedUp`、`Clean_Sector`、`paraFrame`、`VramOptimizer`、`PatchLib`、`GraphicsLib`、`BoxUtil`、`Particle Engine`、`LunaLib`、`LazyLib`、`MagicLib`。
- **可共存但安全降级（零崩溃）**：`MixinLib 1.2.0`（重写 20 个核心类，本 Mod 自动安全让位并退回单核）。
- **底层互斥（启动期自动安全拦截、零崩溃）**：`StarCore / GalaxyKernel`、`SSOptimizer`（请勿与本 Mod 同时加载）。

## 快速安装与下载校验

1. 解压 `starsector-combat-turbo` 文件夹至 `<游戏根目录>/mods/`。
2. 双击 `install.bat` 写入 `-javaagent`（可选双击 `tune.bat` 自动调优内存与 GC），在启动器勾选「多核无损性能优化」启动即可；卸载前请先双击 `uninstall.bat`。

| 发行包 | 适用版本 | 大小 | SHA-256 |
|---|---|---:|---|
| `starsector-combat-turbo-1.0.0-0.98a.zip` | 0.98a-RC8 | `1,302,758 B` | `8F147DC9D47473BD61C71AC441B18024E35FB66A2FD7D8E9A06082D4D5092DE3` |
| `starsector-combat-turbo-1.0.0-0.98.5a.zip` | 0.98.5a-RC10 | `1,302,761 B` | `B99E6DD70DD32219810F4E58DB4834D1137859767389D54F7F05B9C84FE69154` |
```
