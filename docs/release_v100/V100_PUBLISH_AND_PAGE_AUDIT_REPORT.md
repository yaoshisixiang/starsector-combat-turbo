# Starsector Combat Turbo v1.0.0 — Release Page Audit & Publishing Readiness Report

- **Timestamp (UTC)**: `2026-12-25T13:59Z`
- **Handoff Executed**: W2 `seq=147` (`v100_publish_release_and_audit_update_mod_page`)
- **Worktree**: `F:\agy手会话\starsector-combat-turbo\.agy-worktrees\v097_singlethread` (branch `agy/v097_singlethread`)

---

## 1. Side-by-Side Release Page Audit (What Was Stale vs What Was Updated)

We audited all three release surfaces side-by-side against Section 7 of `V100_OFFICIAL_RELEASE_REPORT.md`:
1. **Live GitHub Repo & Release (`https://github.com/yaoshisixiang/starsector-combat-turbo`)**: currently stuck at **`v0.9.5`** (`d62325f`, 2026-12-20; latest release tag `v0.9.5`).
2. **Fossic Chinese Forum Post (`https://www.fossic.org/thread-22374-1-1.html`, local draft `docs/release_v095/FOSSIC_POST_DRAFT.bbcode`)**: currently stuck at **`v0.9.5`**.
3. **In-ZIP `agent-mod/README.md` (inside our v1.0.0 worktree!)**: audit caught **6 stale v0.9.5/0.9.6 remnants** in lines 117–267 (fixed immediately and repackaged!).

### Specific Stale Items Found & Resolved

| Audit Area | Previously on Live GitHub / Fossic (`v0.9.5`) & In-ZIP `README.md` | Updated in v1.0.0 Staged Release Assets & Repackaged In-ZIP `README.md` |
|---|---|---|
| **Version & Patch Count** | GitHub/Fossic on `v0.9.5` (`35` patches); in-ZIP `README.md` lines 117 & 244 still said **`36` patches** & `perShipIsolation` default-OFF | Bumped everywhere to official **v1.0.0**, **47 default-ON** lossless optimizations (`16` Wave 1–3 + `13` Wave 4 + `4` Fighter AI + `3` Campaign + `11` Wave 5 scalar/AI fastpaths), `perShipIsolation` default-ON, Java 17/21/24, `utility: true` |
| **New Pillar 1: `tune.bat`** | Completely absent on GitHub/Fossic | Added full section for `tune.bat` (4G–10G RAM-tiered heap + `-Xss4m` preserving Compressed OOPs against ≥32G regression, target-JRE GenZGC/Shenandoah, 5s live dry-run crash guard, Windows high-perf GPU binding, byte-exact restore via `uninstall.bat`) |
| **New Pillar 2: `Ctrl+Shift+F7` Ship Codex & Safe Suppression** | Old v0.9.5 1-tab toggle panel only | Added full description of zero-LunaLib 2-tab panel: 40px ship thumbnails (80/page), non-blacklist `🟢/🟡/🔴` classification, Tier-1 red-hull & double-confirmed Tier-2 yellow-hull reversible in-memory suppression stored only in `saves/common/combat_turbo_user.properties`, zero 3P Mod disk edits, hard-locked vanilla/player/station/story/boss protection, 100% silent when zero conflicts |
| **Benchmarks (Dual-Scale)** | Old v0.9.4/v0.9.5 Phase 2/4 (`28.81 -> 35.73 FPS`) & R3 FighterAI tables; in-ZIP `README.md` still titled old section as primary `## 实测性能` | Replaced primary tables with **v1.0.0 36-Mod 880+ ship 6× 2×2 mirrored matrix** (`6.18 -> 8.41 CT +36.0% / -90.7% alloc -> 8.75 FR -> 12.08 CT+FR +95.4% ~2.0× / 1% Low 7.71 +82.7% / 7.19 MiB/f -91.2%`) + **Normal everyday 36-Mod+CT+FR 6× uncapped (`vsync=false, fps=10000`)**: `340.9` ships (`306–384`) = **`28.77 FPS`** (`1% Low 15.06`, `adv 21.32ms`, `rnd 11.22ms`, `3.69 MiB/f`, `86.6% >=24 FPS`, `0` errors) and `232.8` ships = **`44.85 FPS`** (peak `61.92 FPS`), plus Temurin 24 solo `48.35 FPS` (`SS_ERR=0`) |
| **AI Tweaks & 11-Mod Compat** | In-ZIP `README.md` lines 264–267 still claimed `"v0.9.5 未复测 BoxUtil / GraphicsLib / AI Tweaks"` | Replaced with v1.0.0 live 11-Mod matrix (Recommended: `FastRendering`; Fully compatible: `HyperNova`, `FR Resource Cache`, `StarFG 1.2.2`, `SpeedUp`, `Clean_Sector`, `paraFrame`, `VramOptimizer`, `PatchLib`, `GraphicsLib`, `BoxUtil`, `Particle Engine`, `LunaLib`, `LazyLib`, `MagicLib`; Safe degraded: `MixinLib 1.2.0`; Hard-guarded conflict: `StarCore/GalaxyKernel`, `SSOptimizer`) + AI Tweaks `aitweaks_use_vanilla_ai=true` live bench (`8.02 -> 12.43 FPS +55.0%` 36-Mod, `20.63 -> 33.34 FPS +61.6%` solo) |
| **Download Checksums & Files** | Old `0.9.5` ZIPs (`969 KB`) | Updated to fresh repackaged v1.0.0 ZIPs containing the cleaned `README.md` |

---

## 2. Fresh Repackaged v1.0.0 Artifacts (Post-Audit Clean `README.md`)

After fixing the 6 stale v0.9.5/36-patch sections inside `agent-mod/README.md`, we re-ran `build.ps1`, `Wave3DistAudit` (`W060AUDIT maxMajor=61 PASS`, `W094AUDIT 1.0.0 47 default-on PASS`), verified 3-JAR SHA-256 parity (`rc8 == rc10 == dist`, byte-for-byte unchanged!), and regenerated both worktree-local v1.0.0 ZIPs via `package-release.ps1`:

| Artifact | Size (bytes) | Entries | SHA-256 |
|---|---:|---:|---|
| `starsector-combat-turbo-1.0.0-0.98a.zip` | `1,303,313` | `13` | `265340C56EB7848247F0ADB354BA4B9F30E81FEBDF3735086AE23E2EDA81B2CF` |
| `starsector-combat-turbo-1.0.0-0.98.5a.zip` | `1,303,316` | `13` | `D8E830066203CED230AA43A1C8D572FA407411306F3D087579A9DC56764BC332` |

3-JAR SHA-256 parity (unchanged from verified RC8/RC10 receipts):
- `agent/combat-turbo-agent.jar`: `52CDE796E883D56303B93947DF005A26FCFD871397AB428DA76E5FC2040B8C9E`
- `jars/combat-turbo-mod.jar`: `4C60AF9650D7EED1D738D8F3963D4B7ABF7BF5959A7669B1E64CF670909FC8D6`
- `installer/combat-turbo-installer.jar`: `9810F52F34ED20AA3CFD6F32DFB5069B125C125B438629A4983132F6C7C411D4`

---

## 3. Staged Release Copy Files & Publishing Gate Status

- **Staged GitHub Release Body**: `docs/release_v100/GITHUB_RELEASE_v1.0.0.md`
- **Staged Fossic Forum Post BBCode**: `docs/release_v100/FOSSIC_POST_v1.0.0.bbcode`
- **Public Publishing Status**: **PAUSED AWAITING EXPLICIT USER CONFIRMATION IN LOCAL CHAT** (per `github-ops` public-write guardrail & local `main` immutability guardrail; note also `yaoshisixiang/starsector-combat-turbo` GitHub `main` (`d62325f`) has a separate commit root from local `F:\agy手会话\starsector-combat-turbo` (`b74e0b1`), so we will update GitHub cleanly via GitHub API / clean clone rather than force-pushing!).
- **Root Repo & Frozen v0.9.6**: `main=b74e0b1` (`0` dirty lines) and v0.9.6 ZIPs remain 100% untouched until user confirms publish scope.
