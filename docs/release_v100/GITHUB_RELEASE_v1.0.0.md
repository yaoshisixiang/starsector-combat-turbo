# 多核无损性能优化 v1.0.0（Starsector Combat Turbo）

适用于 **Starsector `0.98a-RC8`** 与 **`0.98.5a-RC10`** 的双版本纯引擎底层性能优化 Mod（MIT 协议，支持 **Java 17 / 21 / 24**，`utility: true` 可安全中途加入/卸载老存档）。通过 JVM `-javaagent` 在类加载阶段无损改写原版 `com.fs.*` 字节码，默认开启 **47 项**无损优化（含最多 6 核并行战斗 AI 与全链路零分配热路径）。**零玩法数值改动、零 AI 降频、零修改第三方 Mod 文件、不写入存档数据。**

## v1.0.0 正式版核心亮点

1. **47 项默认开启的无损底层优化**：
   - Wave 1–3 战斗核心 16 项 + Wave 4 双通道 6 核原版战斗 AI 与 12 项并发保护（13 项）+ 战机 AI 4 项 + 大地图零分配 3 项 + Wave 5 单线程 AI 与标量几何热路径 11 项（含 `geom-scalar-fastpath`、`perShipIsolation`、`ai-ship-weapon-summary`、`ai-ship-shuttlepod-cache`、`ai-threat-memo` 等）。
2. **游戏内 `Ctrl + Shift + F7` 舰船多核图鉴与双层安全内存禁刷**（零前置，不依赖 LunaLib，不写入存档）：
   - **无黑名单实机机制自检**：纯官方 API 扫描全部非战机舰船，按 `DualLaneGate` 真实运行机制分类展示 40px 舰船缩略图（80 条/页分页）：`🟢 多核并行` / `🟡 单核加速` / `🔴 异常船`。
   - **双层安全可逆内存禁刷（100% 零修改第三方 Mod 磁盘文件）**：`🔴` 异常船可直接点击 `[内存禁刷]`；`🟡` 单核船需经红色风险二次确认解锁后可选禁刷。设置仅存放在 `saves/common/combat_turbo_user.properties`，随时一键恢复；原版船、玩家舰队拥有船、空间站（`STATION`）、不可打捞及剧情/Boss 标签船受硬保护。
   - **一次性静默自检弹窗**：仅在检测到全局冲突或 `🔴` 异常船时弹出一次；正常游玩无冲突时 **100% 静默**。
3. **随包附带一键硬件深度调优脚本 `tune.bat`**：
   - 按物理内存自动分档堆大小（`4G–10G` + `-Xss4m`，故意封顶 `10G` 以保留 JVM Compressed OOPs，避免盲目分配 `≥32G` 导致性能倒退）。
   - 按目标游戏 JRE 版本自动匹配低停顿 GC（Java 21+ 分代 ZGC / Java 17 Shenandoah + `-XX:+AlwaysPreTouch -XX:+DisableExplicitGC`）。
   - 落盘前自动执行 **5 秒实机 `java -version` 防崩预检**，自动绑定 Windows 高性能独显，并支持 `uninstall.bat` 字节级一键还原。

## 实机基准测试（36 个热门大型 Mod，Corretto 21.0.13 + 8G 分代 ZGC，6 倍速）

### 1) 极限 880+ 舰同场 2×2 正交对照（`bench_extreme_modded`，同种子正反 2 轮镜像均值）

| 测试组合 | 平均 FPS | 较纯原版提升 | 1% Low FPS | P99 帧时 | CPU 逻辑 (`adv_ms`) | 渲染 (`rnd_ms`) | 每帧内存分配 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 纯 36-Mod 基线 | 6.18 | — | 4.22 | 221.42 ms | 95.57 ms | 55.11 ms | 81.78 MiB |
| 36-Mod + **仅本 Mod (CT)** | **8.41** | **+36.0%** | **6.09 (+44.3%)** | **154.29 ms (-30.3%)** | **59.10 ms (-38.2%)** | 49.19 ms (-10.7%) | **7.62 MiB (-90.7%)** |
| 36-Mod + **仅 FastRendering** | 8.75 | +41.5% | 5.44 (+28.9%) | 172.74 ms | 92.29 ms (-3.4%) | **17.94 ms (-67.4%)** | 83.93 MiB (+2.6%) |
| 36-Mod + **CT + FR 双开（推荐）** | **12.08** | **+95.4% (~2.0×)** | **7.71 (+82.7%)** | **124.25 ms (-43.9%)** | **60.33 ms (-36.9%)** | **18.11 ms (-67.1%)** | **7.19 MiB (-91.2%)** |

### 2) 日常常规规模团战实测（36-Mod + CT v1.0.0 + FR，6 倍速，关闭帧率上限 `vsync=false / fps=10000`）

| 战场规模 | 平均同场舰船（含战机） | 平均 FPS | 1% Low FPS | 中位 / P99 帧时 | CPU 逻辑 / 渲染 | 每帧分配 / GC 总停顿 | 稳定性 |
|---|---:|---:|---:|---:|---:|---:|---|
| **日常大型会战（~300–400 舰目标）** | **340.9 舰**（全程 306–384，164.3 战机，746.3 弹丸） | **28.77** | **15.06** | `34.83 / 60.04 ms` | `21.32 / 11.22 ms` | **`3.69 MiB`** / `0.68 ms` | `86.6%` 帧 ≥ 24 FPS，0 报错 |
| **中等规模团战（~233 舰）** | 232.8 舰（210–277，100.9 战机） | **44.85** | **29.75** | `21.98 / 28.71 ms` | `13.28 / 7.24 ms` | `2.38 MiB` / `0.63 ms` | 峰值 `61.92 FPS`（验证无上限），0 报错 |

> 说明：6 倍速每实机秒推进 6 倍模拟逻辑，日常 1× / 2× 游玩倍率下更加流畅。另在 **Temurin Java 24** 单人压测（`bench_stress` 6×、ShenandoahGC）实测 **`48.35 FPS`**（1% Low `29.20`，`adv 8.32 ms`，`GC 2.30 ms`，`starsector.log` 0 报错）。

### 3) AI Tweaks 玩家实测提示

在游戏内 LunaSettings 开启 **`aitweaks_use_vanilla_ai = true`**（保留自动瞄准/护盾等玩家辅助，释放 CT 6 核原版 AI 并行）后：
- **36-Mod + CT + FR**：`8.02 FPS` → **`12.43 FPS`（+55.0%）**，1% Low `+50.1%`，每帧分配 `-86.4%`（`basicWorkerHits: 0 → 154,742`）
- **单人压测**：`20.63 FPS` → **`33.34 FPS`（+61.6%）**，1% Low `+104.3%`（快通道 `13.4×`）

## 11 项优化/底层 Mod 实机兼容结论

- **推荐强强联合**：`FastRendering`（GPU 渲染 + CPU 逻辑正交叠加，接近 **2.0×** 提升；`install.bat` 自动适配 `fr.vmparams`）。
- **实机完全兼容（6 核满血、零报错）**：`HyperNova`、`FR Resource Cache`、`StarFG 1.2.2`、`SpeedUp`、`Clean_Sector`、`paraFrame`、`VramOptimizer`、`PatchLib`、`GraphicsLib`、`BoxUtil`、`Particle Engine`、`LunaLib`、`LazyLib`、`MagicLib`。
- **可共存但安全降级（零崩溃）**：`MixinLib 1.2.0`（重写 20 个核心类，本 Mod 自动安全让位并退回单核）。
- **底层互斥（启动期硬拦截保护、零崩溃）**：`StarCore / GalaxyKernel`、`SSOptimizer`（请勿与本 Mod 同时加载）。

## 下载文件与 SHA-256 校验

两个发行包内含完全相同的 3 个 JAR（经 RC8/RC10 双版本 × Corretto 21 / Zulu 17 离线矩阵 `677 + 669` 项全绿及三方哈希一致验证），仅 `mod_info.json` 的 `gameVersion` 不同：

| 文件 | 适用版本 | 大小（字节） | SHA-256 |
|---|---|---:|---|
| `starsector-combat-turbo-1.0.0-0.98a.zip` | Starsector `0.98a-RC8` | `1,303,313` | `265340C56EB7848247F0ADB354BA4B9F30E81FEBDF3735086AE23E2EDA81B2CF` |
| `starsector-combat-turbo-1.0.0-0.98.5a.zip` | Starsector `0.98.5a-RC10` | `1,303,316` | `D8E830066203CED230AA43A1C8D572FA407411306F3D087579A9DC56764BC332` |

内嵌三件套 JAR SHA-256（`0.98a` 与 `0.98.5a` 包逐字节一致）：
- `agent/combat-turbo-agent.jar`：`52CDE796E883D56303B93947DF005A26FCFD871397AB428DA76E5FC2040B8C9E`
- `jars/combat-turbo-mod.jar`：`4C60AF9650D7EED1D738D8F3963D4B7ABF7BF5959A7669B1E64CF670909FC8D6`
- `installer/combat-turbo-installer.jar`：`9810F52F34ED20AA3CFD6F32DFB5069B125C125B438629A4983132F6C7C411D4`

## 快速安装、调优与安全移除

1. 下载对应游戏版本的 ZIP，解压 `starsector-combat-turbo` 文件夹至 `<游戏根目录>/mods/`（勿改名、勿多套一层）。
2. Windows 双击 `mods\starsector-combat-turbo\install.bat` 写入 `-javaagent`（Linux/macOS 运行 `sh install.sh --install`）；推荐可选双击 **`tune.bat`** 一键自动配置内存与分代 ZGC/Shenandoah。
3. 在启动器勾选「多核无损性能优化」进入游戏（老存档直接读档即可）；大地图按 **`Ctrl + Shift + F7`** 打开控制面板与舰船多核图鉴。
4. **安全移除**：退出游戏 → 双击 **`uninstall.bat`**（字节级一键还原安装与调优参数）→ 在启动器取消勾选并删除文件夹，存档不受影响。
