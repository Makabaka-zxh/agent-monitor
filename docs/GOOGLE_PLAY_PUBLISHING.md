# Google Play Store Publishing & Compliance Guide

This guide covers everything required to build, verify, and submit **Agent Monitor** (`com.agentmonitor.live`) to **Google Play Console**, including the compliant `.aab` build pipeline, zero-server reviewer Demo Mode, Data Safety answers, Foreground Service declaration, and ready-to-paste 5-language Store Listings (`zh-CN`, `en-US`, `zh-TW`, `ja-JP`, `ko-KR`).

> **Revised 2026-12-18 (after Claude pre-submission audit, `CLAUDE_PRE_SUBMIT_AUDIT.md`):** Data Safety now declares every data type the app sends to the self-hosted server, including OAuth, Name, Email address (Google linking only), Other user-generated content and Device or other IDs, plus partial deletion. The FGS `dataSync` justification uses the audit §3.3 wording. Store listings no longer say "Official Quotas". AAB packaging now uses `bundletool build-bundle` when available, with a corrected `BundleConfig.pb` fallback.

---

## 0. 上线清单（2.0.2）

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| 版本 | ✅ | `2.0.2` / versionCode `202`，targetSdk 36，minSdk 26 |
| 开发者联系邮箱 | ✅ | `monitor_support@makabaka.dev`（Play 商店页「联系方式」必填；App 内「帮助与反馈」同一地址） |
| 隐私政策网址 | ⏳ 需重新部署 | `https://makabaka-zxh.github.io/agent-monitor/privacy.html`（`.github/workflows/pages.yml` 自动发布；2026-12-18 修订版需先部署再提交） |
| 账号删除网址 | ⏳ 需重新部署 | `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html`（2026-12-18 修订版：写明应用名与开发者 Makabaka、说明本静态页不执行删除、新增「不注销账号删除部分数据」章节）；App 内路径：我的 → 注销并删除账号 |
| 网站 | ✅ | `https://makabaka-zxh.github.io/agent-monitor/` |
| 应用图标 512×512 | ✅ | [`store/google-play/icon-512.png`](../store/google-play/icon-512.png)（符合 Google Play 384×384 安全区与无透明圆角规范） |
| 置顶大图 1024×500（苹果/谷歌浅色风，双语） | ✅ | 中文 [`store/google-play/feature-graphic-zh-CN.png`](../store/google-play/feature-graphic-zh-CN.png) · 英文/默认 [`store/google-play/feature-graphic-en-US.png`](../store/google-play/feature-graphic-en-US.png)（原深色版归档于 `archive-dark/`） |
| 手机宣传套图（8 张 × 中英双语浅色海报，1080×1920） | ✅ | 中文 [`store/google-play/screenshots/zh-CN/`](../store/google-play/screenshots/zh-CN/) · 英文 [`store/google-play/screenshots/en-US/`](../store/google-play/screenshots/en-US/) · 浅色/深色无框界面 [`store/google-play/raw-device-light/`](../store/google-play/raw-device-light/) |
| 商店宣传短片（16:9 1920×1080 MP4，高燃生活版 + 经典深色版） | ✅ | **高燃生活版（推荐）**：中文 [`promo-video-lifestyle-zh-CN.mp4`](../store/google-play/video/promo-video-lifestyle-zh-CN.mp4) · 英文 [`promo-video-lifestyle-en-US.mp4`](../store/google-play/video/promo-video-lifestyle-en-US.mp4)；**经典深色版（保留）**：[`promo-video-zh-CN.mp4`](../store/google-play/video/promo-video-zh-CN.mp4) · [`promo-video-en-US.mp4`](../store/google-play/video/promo-video-en-US.mp4) |
| 五语言应用描述与版本说明 | ✅ | 见下方第 3 节及独立速贴清单 [`store/google-play/STORE_LISTINGS.md`](../store/google-play/STORE_LISTINGS.md) |
| 审核员访问方式 | ✅ | 首次启动的引导可点「跳过」，登录页点「体验演示模式」即可离线体验全部功能（见 2.A） |
| 上传密钥 / Play 应用签名 | ⏳ 需本人 | 按 1. 生成 upload keystore，首次上传时启用 Play App Signing；密钥与密码不要放进仓库，备份两处 |
| AAB 打包 | ✅ 已修复 | `build.ps1` 优先调用 `bundletool build-bundle`；无 bundletool 时回退到修正后的 `BundleConfig.pb`（`Bundletool.version` 字段标签 `0x0A` → `0x12`） |
| 封闭测试 | ⏳ 需本人 | 2023-11-13 之后注册的**个人**开发者账号：至少 12 名测试者连续加入封闭测试 14 天后，才能申请正式版（内部测试不计入） |
| 内容分级问卷 | ⏳ 需本人 | 工具类，无暴力/色情/赌博/用户间公开互动内容，预计 IARC 3+ / Everyone |
| 目标受众 | ⏳ 需本人 | 18 岁以上；不面向儿童 |
| 广告声明 | ⏳ 需本人 | 不含广告 |

### 2.0.2 版本说明（Play「此版本的新功能」，≤500 字符）

与 [`STORE_LISTINGS.md`](../store/google-play/STORE_LISTINGS.md) 完全一致（已去掉「官方额度 / 公式 / 공식」等表述）：

**zh-CN** (140 / 500)

```text
• 扫码一步配对：扫描电脑端二维码即可自动识别自托管服务器地址、登录并完成设备配对
• 用量看板升级：拆分为「服务商额度 / Token 统计 / 每日趋势」，新增缓存命中率、缓存节省金额与等值 API 折算
• 全栈安全与稳定性加固，支持免服务器离线演示模式与中英繁日韩五语切换
```

**en-US** (308 / 500)

```text
• One-scan QR onboarding: scan your computer's pairing QR code to configure your self-hosted server, sign in, and pair in one flow.
• Upgraded Usage Analytics: dedicated Quotas, Tokens & Trends tabs with cache hit rate, cache savings, and public API cost valuation.
• Security hardening & full 5-language UI.
```

**zh-TW** (135 / 500)

```text
• 掃碼一步配對：掃描電腦端配對 QR Code 即可自動帶入自託管伺服器、登入並完成配對
• 用量看板升級：拆分為「服務商額度 / Token 統計 / 每日趨勢」，新增快取命中率、快取節省費用與等值 API 折算
• 全端安全加固，內建免伺服器展示模式與五國語言切換
```

**ja-JP** (161 / 500)

```text
• QRワンステップ設定：PC側のペアリングQRコードを読み取るだけで、サーバー設定・サインイン・ペアリングが完了
• 使用量ダッシュボード刷新：「プロバイダー提供クォータ / トークン / 日次推移」に分割し、キャッシュヒット率・節約額・API相当額換算を追加
• セキュリティ強化、オフラインデモモード、5言語完全対応
```

**ko-KR** (179 / 500)

```text
• 원스텝 QR 설정: 컴퓨터의 페어링 QR 코드를 스캔하면 서버 입력, 로그인, 기기 페어링이 한 번에 완료됩니다.
• 사용량 대시보드 개편: 제공업체 기준 한도 / 토큰 / 일별 추이 탭 분리 및 캐시 적중률·절감액·API 환산 가치 추가
• 보안 강화, 서버 없이 체험 가능한 오프라인 데모 모드 및 5개 국어 지원
```

---

## 1. Dual-Channel Android Packaging (`google-play` vs `github`)

Agent Monitor supports two isolated distribution channels from the same codebase via `android/build.ps1`:

| Capability / Manifest Entry | `-DistributionChannel google-play` (Play Store `.aab` / `.apk`) | `-DistributionChannel github` (Default GitHub Sideload `.apk`) |
| --- | --- | --- |
| Output Artifact | `android/build/monitor-google-play.aab` (Signed App Bundle) + `.apk` | `android/build/monitor-live-test.apk` |
| `targetSdkVersion` / `minSdkVersion` | `36` (Android 16) / `26` (Android 8.0) | `36` / `26` |
| `REQUEST_INSTALL_PACKAGES` | **Stripped** (0 occurrences in Manifest & `classes.dex`) | Included for GitHub Release self-update |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | **Stripped** (`TrackingRemovalListener` excluded from Manifest & DEX) | Included for Xiaomi HyperOS notification dismissal retention |
| In-App Update Action | Opens Google Play Store listing (`market://details?id=...`) | Downloads & verifies SHA-256 GitHub Release APK |
| Per-App Language (`android:localeConfig`) | 5 Languages (`zh-CN`, `en`, `zh-TW`, `ja`, `ko`) kept in base `.aab` | 5 Languages (`zh-CN`, `en`, `zh-TW`, `ja`, `ko`) |
| Offline Reviewer Demo Mode | **Enabled** (`Try Demo Mode / 体验演示模式` on Welcome screen) | Enabled |
| Camera Prominent Disclosure | **Enabled** (Explicit modal before first system camera prompt) | Enabled |
| In-App & Web Account Deletion | **Enabled** (`Account -> Delete Account & Data` + `/account-deletion.html`) | Enabled |

### Build Production Signed `.aab` for Google Play Upload

1. Generate your upload keystore once (keep it outside the Git repository):
   ```powershell
   keytool -genkeypair -v -keystore upload-keystore.jks -keyalg RSA -keysize 4096 -validity 10000 -alias monitor-upload
   ```
2. Build and verify the release Android App Bundle (`.aab`):
   ```powershell
   $env:MONITOR_KEYSTORE_PASSWORD = "<your-keystore-password>"
   $env:MONITOR_KEY_PASSWORD = "<your-key-password>"
   .\android\build.ps1 `
     -Release `
     -DistributionChannel google-play `
     -Bundle `
     -KeyStorePath "C:\path\to\upload-keystore.jks" `
     -KeyAlias "monitor-upload"
   ```
   To package the bundle with the official tool, also pass `-BundletoolJar "C:\path\to\bundletool-all.jar"` or set `MONITOR_BUNDLETOOL_JAR` / `BUNDLETOOL_JAR`.

   `build.ps1` automatically compiles resources via `aapt2 --proto-format`. **If bundletool is available**, it packs a `base` module zip, runs `bundletool build-bundle --config BundleConfig.json` and then `bundletool validate`. **Otherwise** it writes a hand-encoded `BundleConfig.pb`. That fallback is fixed as of 2026-12-18: `Bundletool.version` is now encoded as field 2 (tag `0x12`) instead of the reserved field 1 (tag `0x0A`), which Play/bundletool rejected. Either path generates a config that disables `LANGUAGE` splitting (so runtime in-app language switching works immediately across all 5 languages without Play Feature Delivery delay), signs `android/build/monitor-google-play.aab` with `jarsigner`, and runs automated Manifest + DEX compliance checks verifying zero restricted self-updater or `NotificationListenerService` tokens remain.
3. Verify before upload (never paste passwords into files or chat):
   ```powershell
   keytool -printcert -jarfile android\build\monitor-google-play.aab   # must NOT be CN=Monitor Local Test (debug)
   java -jar bundletool-all.jar validate --bundle=android\build\monitor-google-play.aab
   ```

---

## 2. Google Play Console Declarations (Copy-Paste Ready)

### A. App Access (Play Console -> Policy -> App Content -> App Access)
Select **"All or some functionality is restricted"** and add the following instruction so Google Play reviewers can test the entire app in one tap without deploying a server:

- **Instruction Name:** `One-Tap Offline Demo Mode (No Server Required)`
- **Instructions for Reviewers:**
  > Agent Monitor is a client for user-deployed self-hosted sync servers. To allow immediate full-feature review without setting up a server or entering credentials:
  > 1. Launch the app. A short welcome guide appears on first launch — tap **"Skip"** (`跳过`) in the top corner, or swipe to its last page.
  > 2. Tap **"Try Demo Mode"** (`体验演示模式`).
  > 3. You will enter the complete 4-tab workbench preloaded with realistic multi-computer AI coding sessions, live conversation streams, code diff hunks, interactive remote approval/reply simulation, 7-day Token & Equivalent API Cost analytics, and 5-language switching (`Account -> Language`).

- **Recommended second instruction set (audit H7):** `Full review server`. Provide a temporary HTTPS review server URL plus a re-creatable test username/password **typed directly into Play Console** (never stored in this repo). Steps: Skip → Server address → enter URL → Sign in → Account → Delete Account & Data. Keep the server online until approval, and enter the same credentials under *Testing → Pre-launch report → Settings*.

### B. Privacy Policy & Account Deletion URLs
The repository publishes static copies to GitHub Pages (`.github/workflows/pages.yml`, built by `scripts/build_pages.py`):
- **Privacy Policy URL:** `https://makabaka-zxh.github.io/agent-monitor/privacy.html`
- **Account Deletion URL (Data Safety -> Manage how data is deleted):** `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html`
- Self-hosted hubs also serve the same pages at `https://<your-server>/privacy.html` and `/account-deletion.html`. Only the copy on the user's own server can delete the account. The GitHub Pages copy is an informational page that names the app and developer (Makabaka), states that Makabaka stores no accounts, and documents full and partial deletion.
- **Partial deletion section** (for "Delete some data without deleting account"): `account-deletion.html` → *Delete Specific Data Without Deleting Your Account* (remove a paired computer, clear synced task history, remove avatar, turn off Output Sync).
- **In-App Deletion Path:** `Account (bottom tab) -> Delete Account & Data -> Delete Permanently`

### C. Data Safety Questionnaire Answers

Agent Monitor connects only to the **user's own self-hosted server**. Makabaka (the developer) receives no data. Declaring data sent to a user-run server as "collected" is the conservative approach. Once it is declared, the list **must be complete**:

| Play Console Question | Answer |
| --- | --- |
| Does your app collect or share any of the required user data types? | **Yes** — collected (sent to the user's own server over HTTPS). **Not shared** with any third party. |
| Is all of the user data collected by your app encrypted in transit? | **Yes** (HTTPS enforced; `usesCleartextTraffic=false`; https-only check in `ServerSettings` / `NativeOrigin`) |
| Account creation methods | **Username and password** + **OAuth** (Google Sign-In linking, available when the self-hosted server enables `google_login`) |
| Do you provide a way for users to request that their data is deleted? | **Yes**: in-app `Account → Delete Account & Data`, plus URL `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html` |
| Delete some data without deleting the account? | **Yes**: remove a paired computer, clear synced task history, remove avatar, turn off Output Sync (documented on the deletion page) |

**Data types (all: Collected · Not shared · Not processed ephemerally · Encrypted in transit):**

| Category → Data type | Required / Optional | Purposes | What it is |
| --- | --- | --- | --- |
| Personal info → **User IDs** | Required | App functionality, Account management | Username on the self-hosted server |
| Personal info → **Name** | Optional | App functionality, Account management | Optional nickname / display name |
| Personal info → **Email address** | Optional | Account management | Only when the user links Google Sign-In; the server stores the Google account ID + email (`google_identity` table). *Added beyond the audit's list because the server stores it.* |
| Photos and videos → **Photos** | Optional | App functionality, Account management | Avatar image; up to 3 screenshot attachments (EXIF stripped) |
| App activity → **Other user-generated content** | Required | App functionality | Task replies, new-task prompts, dictated text (system speech recognizer → text only) |
| Device or other IDs → **Device or other IDs** | Required | App functionality, Account management | Device access token / reader ID and device name used for pairing |

**Not collected:** Audio (speech recognition is done by the system recognizer, and the app receives text only), camera images (QR frames are decoded in memory), location, contacts, financial info, health, web browsing, app interactions, crash logs, diagnostics, Advertising ID (`AD_ID` not declared; no third-party SDKs).

### D. Foreground Service Permission Declaration (`FOREGROUND_SERVICE_DATA_SYNC`)

- **Declared Foreground Service Type:** `dataSync`
- **Copy-Paste Justification for Play Console** (audit §3.3 wording):
  > TrackingService (dataSync) starts only when the user taps 'Live Tracking' on a running coding task or enables quota alerts. It continuously downloads task progress/status from the user's self-hosted HTTPS server to update an ongoing notification with a Stop action. It stops when the task ends, the user taps Stop, or the system timeout fires. Deferring this would make the progress shown to the user stale; it cannot be done with WorkManager because updates must be continuous while the task runs.
- **Video Demonstration Steps (≤30 seconds, unlisted YouTube link, recorded on Android 14+):**
  1. Open the app into a live paired server (or show the task detail tracking sheet).
  2. Open an active running task (`Running / 进行中`) and tap **Track Live (`开启追踪`)**.
  3. Pull down the Android notification shade / lock screen to show the ongoing live progress notification updating in real time.
  4. Tap **Stop (`停止跟踪`)** on the notification and show the foreground notification dismissing immediately.

---

## 3. Five-Language Google Play Store Listings

Synced verbatim from the revised [`STORE_LISTINGS.md`](STORE_LISTINGS.md) (2026-12-18). Character counts were recomputed; all are within the limits: **App Name ≤ 30**, **Short Description ≤ 80**, **Full Description ≤ 4000**, **Release Notes ≤ 500**. The earlier draft listings in this section (titles like `Agent Monitor Workbench`, "Official Quotas") are retired. Paste only the text below.

### 1) 简体中文 (`zh-CN`)

- **应用名称 (23 / 30 字符)：**
  ```text
  Agent Monitor: AI 编程工作台
  ```

- **简短说明 (57 / 80 字符)：**
  ```text
  远程查看、审批并继续多台电脑上的 Claude Code、Codex 与 Antigravity 自托管编程任务。
  ```

- **此版本的新功能 / 版本说明 (140 / 500 字符)：**
  ```text
  • 扫码一步配对：扫描电脑端二维码即可自动识别自托管服务器地址、登录并完成设备配对
  • 用量看板升级：拆分为「服务商额度 / Token 统计 / 每日趋势」，新增缓存命中率、缓存节省金额与等值 API 折算
  • 全栈安全与稳定性加固，支持免服务器离线演示模式与中英繁日韩五语切换
  ```

- **完整说明 (1,155 / 4,000 字符)：**
  ```text
  Agent Monitor 是一款面向开发者的开源、自托管多端编程工作台，支持在 Android 手机上实时查看、单次审批并远程继续多台电脑（Windows、macOS、Linux）上的 Claude Code、Codex 与 Antigravity 编程会话。

  离开电脑桌后，不必再守在屏幕前等待长耗时编译、重构或权限确认——所有电脑上的 AI 编程进度、代码差异与配额余量尽在口袋之中，且数据完全由您自己掌控。

  【核心功能】
  • 多电脑、三工具统一工作台：配对多台开发主机后，按实时列表或项目目录聚合全部任务，清晰区分执行中、等待批准、等待回答与已完成会话，支持纯本地多关键词快速检索。
  • 实时对话流与语法高亮 Git Diff：在手机端流畅阅读思考推理过程、工具调用、终端输出与 Markdown 最终答复；逐文件展开查看 +新增 / -删除 代码变更块，并可一键远程触发工作区单测校验。
  • 远程单次核对批准与跨工具转交：完整核对待执行命令与受控工作目录后执行「仅允许这一次」或「拒绝」（自动收窄桌面高权限模式，绝不静默扩权）；遇到单一工具配额瓶颈时可一键跨 AI 工具接力转交上下文。
  • 配额感知新建任务与多模态直传：根据各工具实时剩余额度智能推荐派发目标，支持从零远程发起新任务、语音口述指令，以及附带最多 3 张截图直传电脑会话（客户端自动压缩并剥离 EXIF 元数据）。
  • 服务商额度与等值 API 折算：通过 24 段精密刻度条直观呈现服务商报告的 5 小时与每周滚动额度及重置倒计时；同时提供本地去重 Token 统计、缓存命中率、缓存节省金额与公开标准 API 等值算力折算。
  • 桌面小组件与实况进度通知：提供 2×2、2×4、4×4 桌面小组件，并支持对长耗时任务开启 Android 实时进度通知（通知栏随时可一键停止）。
  • 免服务器演示模式与五国语言：首次打开点击「体验演示模式」即可离线体验完整工作台；内置简体中文、English、繁體中文、日本語、한국어 五种语言自由切换。

  【隐私优先 · 纯自托管架构】
  • 零广告、零第三方统计或跨应用追踪 SDK，开发者不运营任何中心化数据收集云。
  • 所有会话与用量数据仅通过 HTTPS 与您自行部署的 Agent Monitor 服务同步，各 AI 编程工具本身的登录凭据始终保留在您的开发电脑上。
  • 支持在应用内（「我的 → 注销并删除账号」）或自建网页端随时一键永久删除账号及全部关联数据。

  【独立开源声明】
  Agent Monitor 是采用 MIT 许可证发布的独立开源伴侣工具，与 Anthropic、OpenAI 或 Google 无任何隶属、合作或官方背书关系；文中提及的工具名称仅用于说明兼容性。
  ```


### 2) English (`en-US`)

- **App Name (26 / 30 chars):**
  ```text
  Agent Monitor: AI Code Hub
  ```

- **Short Description (77 / 80 chars):**
  ```text
  Self-hosted workbench to track & control Claude Code, Codex, and Antigravity.
  ```

- **Release Notes / What's New (308 / 500 chars):**
  ```text
  • One-scan QR onboarding: scan your computer's pairing QR code to configure your self-hosted server, sign in, and pair in one flow.
  • Upgraded Usage Analytics: dedicated Quotas, Tokens & Trends tabs with cache hit rate, cache savings, and public API cost valuation.
  • Security hardening & full 5-language UI.
  ```

- **Full Description (2,946 / 4,000 chars):**
  ```text
  Agent Monitor is an open-source, self-hosted mobile workbench designed for developers running AI coding agents—compatible with Claude Code, Codex, and Antigravity—across multiple computers.

  Step away from your desk without losing visibility over long builds, refactors, or permission prompts. Track live progress, inspect syntax-highlighted code diffs, approve single-turn commands, and monitor rolling provider quotas across Windows, macOS, and Linux machines while keeping 100% ownership of your data.

  KEY FEATURES
  • Unified Multi-Computer Workbench: Aggregate active, pending-approval, and completed sessions across all your paired machines. Switch effortlessly between flat list view and project workspace grouping, with local-only multi-keyword filtering.
  • Live Stream, Git Diffs & Remote Test Runner: Read live reasoning traces, tool calls, terminal outputs, and Markdown answers on the go. Expand portrait-friendly, syntax-highlighted Git diff hunks (+additions / -deletions) and trigger workspace test suites remotely in one tap.
  • Scoped Single-Turn Approvals & Agent Handoff: Review exact command strings and working directories before allowing an operation once or denying it—remote continuation automatically narrows elevated desktop modes to safe confirmation boundaries. Hand off task context seamlessly across agents when needed.
  • Quota-Aware Remote Dispatch & Multimodal Input: Start new remote tasks against verified project workspaces with live remaining-quota recommendations. Attach up to 3 screenshots or photos (EXIF metadata stripped client-side) or dictate instructions via native voice input.
  • Provider-reported quotas & Equivalent API Valuation: View provider-reported 5-hour and weekly rolling quota windows on 24-segment precision meters with reset countdowns, alongside deduplicated local Token analytics, cache hit rates, cache USD savings, and public API cost equivalents.
  • Home Widgets & Live Progress Notifications: Pin 2×2, 2×4, or 4×4 home screen widgets and opt into live progress notifications for long-running sessions with one-tap stop control.
  • Instant Offline Demo Mode & 5 Languages: Tap "Try Demo Mode" on the welcome screen to explore every capability offline before setting up your own server. Built-in support for English, Simplified Chinese, Traditional Chinese, Japanese, and Korean.

  PRIVACY-FIRST & 100% SELF-HOSTED
  • Zero ads, zero third-party analytics, and zero developer-operated cloud telemetry.
  • All synced data travels strictly over HTTPS between your devices and the personal Agent Monitor server you host yourself. You can permanently delete your account and all synced server data anytime in-app (Account -> Delete Account & Data).

  DISCLAIMER
  Agent Monitor is an independent open-source companion project (MIT License) and is not affiliated with, endorsed by, or sponsored by Anthropic, OpenAI, or Google. Product names are referenced solely to describe protocol compatibility.
  ```


### 3) 繁體中文 (`zh-TW`)

- **應用程式名稱 (23 / 30 字元)：**
  ```text
  Agent Monitor: AI 程式工作台
  ```

- **簡短說明 (57 / 80 字元)：**
  ```text
  遠端檢視、審批並接續多台電腦上的 Claude Code、Codex 與 Antigravity 自託管開發任務。
  ```

- **此版本的新功能 (135 / 500 字元)：**
  ```text
  • 掃碼一步配對：掃描電腦端配對 QR Code 即可自動帶入自託管伺服器、登入並完成配對
  • 用量看板升級：拆分為「服務商額度 / Token 統計 / 每日趨勢」，新增快取命中率、快取節省費用與等值 API 折算
  • 全端安全加固，內建免伺服器展示模式與五國語言切換
  ```

- **完整說明 (887 / 4,000 字元)：**
  ```text
  Agent Monitor 是一款專為開發者打造的開源、自託管行動工作台，讓你在 Android 手機上統一檢視、單次審批並遠端接續多台電腦（Windows、macOS、Linux）上的 Claude Code、Codex 與 Antigravity 程式開發工作階段。

  離開座位後無須守在螢幕前等待長時間編譯或權限確認，隨時掌握每台電腦的 AI 開發進度、程式碼變更與配額餘量，資料完全由您自主掌控。

  【核心功能】
  • 多電腦統一工作台：支援以即時清單或專案目錄檢視所有連線主機的執行中、待批准與已完成任務，提供純本機關鍵字快速篩選。
  • 即時對話流與語法高亮 Git Diff：流暢閱讀推理過程、工具呼叫、終端機輸出與 Markdown 回覆；逐檔展開檢視 +新增 / -刪除 程式碼差異，並支援一鍵遠端執行工作區單元測試。
  • 遠端單次核對批准與跨工具轉交：完整核對指令內容與工作目錄後單次放行或拒絕；支援在不同 AI 開發工具間一鍵轉交任務脈絡。
  • 配額感知遠端新建與多模態直傳：依據即時剩餘額度智慧推薦代理工具，支援遠端發起新任務、語音口述輸入，以及附帶最多 3 張截圖（自動剝離 EXIF 隱私資訊）。
  • 服務商額度與等值 API 成本換算：24 段精密刻度呈現服務商回報的 5 小時與每週額度及重置倒數，並提供本機去重 Token 統計、快取命中率、快取節省金額與公開 API 等值折算。
  • 桌面小工具、展示模式與五語介面：內建 2×2、2×4、4×4 桌面小工具與即時進度通知；歡迎頁提供免伺服器的「體驗展示模式」，支援繁體中文、簡體中文、English、日本語、한국어 切換。

  【隱私優先 · 純自託管架構】
  零廣告、零第三方追蹤 SDK。所有同步資料僅儲存於您自行部署的 HTTPS 伺服器，隨時可於「我的 → 註銷並刪除帳號」一鍵永久刪除帳號與資料。

  【獨立開源聲明】
  Agent Monitor 為獨立開源專案（MIT 授權），與 Anthropic、OpenAI 或 Google 無隸屬或官方背書關係；提及之工具名稱僅供相容性說明。
  ```


### 4) 日本語 (`ja-JP`)

- **アプリ名 (25 / 30 文字)：**
  ```text
  Agent Monitor: AI開発ワークベンチ
  ```

- **簡単な説明 (61 / 80 文字)：**
  ```text
  複数PCの Claude Code・Codex・Antigravity を遠隔確認・承認・継続できるセルフホスト型アプリ。
  ```

- **最新情報 / リリースノート (161 / 500 文字)：**
  ```text
  • QRワンステップ設定：PC側のペアリングQRコードを読み取るだけで、サーバー設定・サインイン・ペアリングが完了
  • 使用量ダッシュボード刷新：「プロバイダー提供クォータ / トークン / 日次推移」に分割し、キャッシュヒット率・節約額・API相当額換算を追加
  • セキュリティ強化、オフラインデモモード、5言語完全対応
  ```

- **詳しい説明 (1,092 / 4,000 文字)：**
  ```text
  Agent Monitor は、複数のコンピュータ（Windows・macOS・Linux）で稼働する AI コーディングエージェント（Claude Code、Codex、Antigravity 対応）を Android スマートフォンからリアルタイムに確認・承認・継続できる、オープンソースのセルフホスト型ワークベンチです。

  デスクを離れている間も、長時間のビルドやリファクタリング、権限確認プロンプトをスマホひとつで安全に把握・操作できます。

  【主な機能】
  • マルチPC統合ワークベンチ：複数マシンの実行中・承認待ち・完了セッションをリストまたはプロジェクト単位で集約表示。端末内完結の高速キーワード検索を搭載。
  • ライブ会話ストリーム＆Git差分（Diff）表示：推論プロセス、ツール呼び出し、ターミナル出力、シンタックスハイライト付きの Git Diff（+追加 / -削除）を快適に確認し、ワンタップでワークスペースのテスト実行も可能。
  • スコープ明示の1回承認＆エージェント引き継ぎ：実行コマンドと作業ディレクトリを確認した上で「1回のみ許可」または「拒否」を実行。別エージェントへのコンテキスト引き継ぎにも対応。
  • 残枠に応じた新規タスク作成＆画像添付：各ツールのリアルタイム残枠に基づく推奨表示、最大3枚のスクリーンショット添付（EXIF自動削除）、音声入力での新規リモートタスク開始に対応。
  • プロバイダー提供クォータ＆API相当額換算：プロバイダーが提供する5時間／週間のローリング残枠とリセット残り時間を24分割メーターで可視化。重複排除済みトークン統計、キャッシュヒット率、キャッシュ節約額、公開API単価ベースの相当額を表示。
  • ウィジェット＆オフラインデモモード：2×2 / 2×4 / 4×4 ホームウィジェットとライブ進捗通知に対応。サーバー構築前にすぐ試せる「デモモード」と5言語（日本語・英語・簡体字・繁体字・韓国語）切り替えを内蔵。

  【プライバシー重視のセルフホスト設計】
  広告やサードパーティ製トラッキング SDK は一切含まれません。すべてのデータはご自身が運用する HTTPS サーバーとのみ同期され、アプリ内からいつでもアカウントとデータを完全削除できます。

  【免責・独立プロジェクト表記】
  Agent Monitor は MIT ライセンスの独立したオープンソースプロジェクトであり、Anthropic、OpenAI、Google とは提携・承認関係にありません。記載の製品名は互換性説明のためにのみ使用しています。
  ```


### 5) 한국어 (`ko-KR`)

- **앱 이름 (25 / 30 자)：**
  ```text
  Agent Monitor: AI 코딩 워크벤치
  ```

- **간단한 설명 (62 / 80 자)：**
  ```text
  여러 PC의 Claude Code, Codex, Antigravity 작업을 확인·승인하는 셀프 호스팅 워크벤치
  ```

- **새로운 기능 / 출시 노트 (179 / 500 자)：**
  ```text
  • 원스텝 QR 설정: 컴퓨터의 페어링 QR 코드를 스캔하면 서버 입력, 로그인, 기기 페어링이 한 번에 완료됩니다.
  • 사용량 대시보드 개편: 제공업체 기준 한도 / 토큰 / 일별 추이 탭 분리 및 캐시 적중률·절감액·API 환산 가치 추가
  • 보안 강화, 서버 없이 체험 가능한 오프라인 데모 모드 및 5개 국어 지원
  ```

- **자세한 설명 (1,233 / 4,000 자)：**
  ```text
  Agent Monitor는 여러 컴퓨터(Windows, macOS, Linux)에서 실행 중인 AI 코딩 에이전트(Claude Code, Codex, Antigravity 호환)를 Android 스마트폰에서 실시간으로 모니터링하고 원격으로 승인·제어할 수 있는 오픈소스 셀프 호스팅 워크벤치입니다.

  자리를 비웠을 때도 긴 빌드나 리팩터링, 권한 승인 요청을 놓치지 않고 내 데이터를 직접 통제하며 안전하게 작업을 이어갈 수 있습니다.

  [주요 기능]
  • 멀티 컴퓨터 통합 워크벤치: 연결된 모든 컴퓨터의 진행 중, 승인 대기, 완료 세션을 목록 또는 프로젝트 폴더별로 한눈에 확인하고 로컬 키워드 검색으로 빠르게 필터링합니다.
  • 실시간 스트림 및 구문 강조 Git Diff: 추론 과정, 도구 호출, 터미널 출력 및 색상 강조된 Git Diff(+추가 / -삭제)를 모바일에 최적화된 화면으로 검토하고 원탭으로 원격 테스트를 실행할 수 있습니다.
  • 안전한 1회 승인 및 에이전트 간 인계: 실행할 명령어와 작업 디렉터리를 정확히 확인한 뒤 1회 허용 또는 거부할 수 있으며, 에이전트 간 컨텍스트 인계를 지원합니다.
  • 잔여 한도 기반 원격 작업 시작 및 이미지 첨부: 실시간 잔여 한도를 비교해 최적의 도구를 추천하며, 최대 3장의 스크린샷 첨부(클라이언트 EXIF 자동 제거)와 음성 입력으로 새 작업을 원격 시작할 수 있습니다.
  • 제공업체 기준 한도 및 동등 API 비용 환산: 제공업체가 보고한 5시간 및 주간 한도와 초기화 카운트다운을 24단계 정밀 미터로 표시하고, 중복 제거된 토큰 통계, 캐시 적중률, 캐시 절감액 및 공개 API 요금 기준 환산 가치를 제공합니다.
  • 홈 위젯 및 오프라인 데모 모드: 2×2, 2×4, 4×4 위젯과 실시간 진행 알림을 지원하며, 서버 구축 전 바로 둘러볼 수 있는 '데모 모드 체험'과 5개 국어(한국어, 영어, 중국어 간체/번체, 일본어) 전환을 제공합니다.

  [프라이버시 중심 셀프 호스팅]
  광고 및 제3자 분석·추적 SDK가 전혀 없습니다. 모든 데이터는 사용자가 직접 운영하는 HTTPS 서버에만 저장되며, 앱 내('계정 → 계정 및 데이터 삭제')에서 언제든 영구 삭제할 수 있습니다.

  [독립 오픈소스 안내]
  Agent Monitor는 MIT 라이선스로 배포되는 독립 오픈소스 프로젝트이며, Anthropic, OpenAI, Google과 제휴하거나 공식 보증된 서비스가 아닙니다. 언급된 제품명은 호환성 설명 목적으로만 사용됩니다.
  ```
