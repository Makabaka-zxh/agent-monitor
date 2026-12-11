# Google Play Store Publishing & Compliance Guide

This guide covers everything required to build, verify, and submit **Agent Monitor** (`com.agentmonitor.live`) to **Google Play Console**, including the compliant `.aab` build pipeline, zero-server reviewer Demo Mode, Data Safety answers, Foreground Service declaration, and ready-to-paste 5-language Store Listings (`zh-CN`, `en-US`, `zh-TW`, `ja-JP`, `ko-KR`).

---

## 0. 上线清单（2.0.0）

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| 版本 | ✅ | `2.0.0` / versionCode `200`，targetSdk 36，minSdk 26 |
| 开发者联系邮箱 | ✅ | `monitor_support@makabaka.dev`（Play 商店页「联系方式」必填；App 内「帮助与反馈」同一地址） |
| 隐私政策网址 | ✅ | `https://makabaka-zxh.github.io/agent-monitor/privacy.html`（`.github/workflows/pages.yml` 自动发布） |
| 账号删除网址 | ✅ | `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html`；App 内路径：我的 → 注销并删除账号 |
| 网站 | ✅ | `https://makabaka-zxh.github.io/agent-monitor/` |
| 应用图标 512×512 | ✅ | [`store/google-play/icon-512.png`](../store/google-play/icon-512.png) |
| 置顶大图 1024×500 | ✅ | [`store/google-play/feature-graphic.png`](../store/google-play/feature-graphic.png) |
| 手机截图（2–8 张，9:16） | ✅ | [`store/google-play/screenshots/`](../store/google-play/screenshots/)，由演示模式实机截取，`make_assets.py shots` 统一加框 |
| 审核员访问方式 | ✅ | 首次启动的引导可点「跳过」，登录页点「体验演示模式」即可离线体验全部功能（见 2.A） |
| 上传密钥 / Play 应用签名 | ⏳ 需本人 | 按 1. 生成 upload keystore，首次上传时启用 Play App Signing；密钥不要放进仓库 |
| 封闭测试 | ⏳ 需本人 | 2023-11-13 之后注册的**个人**开发者账号：至少 12 名测试者连续加入封闭测试 14 天后，才能申请正式版（内部测试不计入） |
| 内容分级问卷 | ⏳ 需本人 | 工具类，无暴力/色情/赌博/用户间公开互动内容，预计 IARC 3+ / Everyone |
| 目标受众 | ⏳ 需本人 | 18 岁以上；不面向儿童 |
| 广告声明 | ⏳ 需本人 | 不含广告 |

### 2.0.0 版本说明（Play「此版本的新功能」，≤500 字符）

- **zh-CN**：全新首次引导：扫一下电脑端的配对二维码即可自动填好服务器、登录并完成配对；用量页拆分为官方额度 / Token 统计 / 每日趋势；新增帮助与反馈；五种语言完整适配。
- **en-US**: New first-run setup: scan your computer's pairing QR code to fill in the server, sign in and pair in one go. Usage is now split into Quotas, Tokens and Trends. New Help & Feedback. Full support for five languages.
- **zh-TW**：全新首次引導：掃一下電腦端的配對 QR Code 即可自動填好伺服器、登入並完成配對；用量頁拆分為官方額度 / Token 統計 / 每日趨勢；新增說明與回饋；五種語言完整支援。
- **ja-JP**：初回セットアップを刷新。PC のペアリング QR コードを読み取るだけで、サーバー入力・サインイン・ペアリングまで完了します。使用量は「クォータ / トークン / 推移」に分割。ヘルプとフィードバックを追加し、5 言語に完全対応。
- **ko-KR**: 새로운 첫 실행 설정: 컴퓨터의 페어링 QR 코드를 스캔하면 서버 입력, 로그인, 페어링이 한 번에 끝납니다. 사용량을 한도 / 토큰 / 추이로 나누었고, 도움말 및 피드백을 추가했으며 5개 언어를 완전 지원합니다.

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
   `build.ps1` automatically compiles resources via `aapt2 --proto-format`, generates a `BundleConfig.pb` that disables `LANGUAGE` splitting (so runtime in-app language switching works immediately across all 5 languages without Play Feature Delivery delay), signs `android/build/monitor-google-play.aab` with `jarsigner`, and runs automated Manifest + DEX compliance checks verifying zero restricted self-updater or `NotificationListenerService` tokens remain.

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

### B. Privacy Policy & Account Deletion URLs
The repository publishes static copies to GitHub Pages (`.github/workflows/pages.yml`, built by `scripts/build_pages.py`):
- **Privacy Policy URL:** `https://makabaka-zxh.github.io/agent-monitor/privacy.html`
- **Account Deletion URL (Data Safety -> Manage how data is deleted):** `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html`
- Self-hosted hubs also serve the same pages at `https://<your-domain>/privacy.html` and `/account-deletion.html` (the hub copy can delete the account directly).
- **In-App Deletion Path:** `Account (bottom tab) -> Delete Account & Data -> Delete Permanently`

### C. Data Safety Questionnaire Answers

Because Agent Monitor connects exclusively to the **user's own self-hosted server** and transmits zero data to the developer or any third party:

| Play Console Question | Recommended Answer / Notes |
| --- | --- |
| Does your app collect or share any of the required user data types? | **Yes** (if declaring self-hosted account login & optional profile avatar transmitted over HTTPS to the user's configured server) — **Collected, NOT Shared with any third party** |
| Is all of the user data collected by your app encrypted in transit? | **Yes** (Strict HTTPS / TLS origin validation enforced by `NativeOrigin` / `ServerOrigin`) |
| Do you provide a way for users to request that their data is deleted? | **Yes** (Both in-app `Account -> Delete Account & Data` and web URL `/account-deletion.html`) |
| Data Types (Account Info) | **User IDs / Username** (Required for account authentication on user's server; ephemeral/deletable by user) |
| Data Types (Photos / Avatar — Optional) | **Photos** (Optional only if user chooses an avatar image in `Edit Profile`; never collected silently; Camera QR scan processes frames strictly in volatile memory and never stores images) |
| Advertising ID / Analytics / Crash SDKs | **None** (`AD_ID` not declared; zero third-party SDKs) |

### D. Foreground Service Permission Declaration (`FOREGROUND_SERVICE_DATA_SYNC`)

- **Declared Foreground Service Type:** `dataSync`
- **Copy-Paste Justification for Play Console:**
  > Users explicitly initiate live session tracking by tapping "Track Live" (`开启追踪`) on a running remote AI coding task and selecting a tracking duration. The `dataSync` foreground service synchronizes real-time task state transitions, step completion progress, and pending approval alerts from the user's paired computer server to an ongoing Android Live Updates notification so the user is alerted immediately when a long-running build or code generation turn finishes or blocks on user approval. The ongoing notification provides a prominent one-tap "Stop" action, and the service stops automatically as soon as the task finishes, the user taps Stop, or `Service.onTimeout()` is invoked by Android 15+.
- **Video Demonstration Steps (30 seconds):**
  1. Open the app into a live paired server (or show the task detail tracking sheet).
  2. Open an active running task (`Running / 进行中`) and tap **Track Live (`开启追踪`)**.
  3. Pull down the Android notification shade / lock screen to show the ongoing live progress notification updating in real time.
  4. Tap **Stop (`停止跟踪`)** on the notification and show the foreground notification dismissing immediately.

---

## 3. Five-Language Google Play Store Listings

Character limits enforced by Google Play:
- **App Name:** max 30 characters
- **Short Description:** max 80 characters
- **Full Description:** max 4000 characters

### 1) English (`en-US`)

- **App Name (23 chars):**
  `Agent Monitor Workbench`
- **Short Description (77 chars):**
  `Monitor & control Claude Code, Codex, and Antigravity across your computers.`
- **Full Description:**
  ```text
  Agent Monitor is a clean, self-hosted mobile and desktop workbench for developers who run AI coding agents—Claude Code, OpenAI Codex, and Antigravity—across one or more computers.

  Instead of staying glued to your desk waiting for long builds, refactors, or permission prompts, keep every computer's AI sessions in your pocket with end-to-end control over your own data.

  KEY FEATURES
  • Multi-Computer Unified Workbench: View active, pending-approval, and completed sessions from Windows, macOS, and Linux machines in one place, grouped by list or project folder.
  • Live Conversation Stream & Code Diffs: Inspect real-time reasoning, tool calls, terminal command outputs, and syntax-highlighted Git diff hunks on the go.
  • Remote Replies, Approvals & Cross-Agent Handoff: Answer agent questions, approve or deny single-turn operations, queue follow-up instructions, start new remote tasks, or hand off context seamlessly between Claude Code, Codex, and Antigravity.
  • Official Quotas & Equivalent API Cost Valuation: Track real provider quota windows with reset countdowns alongside deduplicated local Token analytics, cache hit rates, cache savings, and public API cost equivalents.
  • Android Live Updates & Home Widgets: Pin 2×2, 2×4, or 4×4 home screen widgets and opt into live progress notifications for long-running tasks.
  • Instant Demo Mode: Tap "Try Demo Mode" on the welcome screen to explore every feature offline before deploying your self-hosted server.
  • Native 5-Language Support: Seamlessly switch between English, Simplified Chinese, Traditional Chinese, Japanese, and Korean.

  PRIVACY-FIRST & SELF-HOSTED
  Agent Monitor contains zero ads, zero third-party analytics, and zero developer-operated cloud tracking. Your sessions and tokens sync strictly over HTTPS with the personal Agent Monitor Hub you host yourself, and you can permanently delete your account and synced data anytime in-app.
  ```

### 2) 简体中文 (`zh-CN`)

- **应用名称 (19 chars):**
  `Agent Monitor 编程工作台`
- **简短说明 (52 chars):**
  `随时查看并远程接续多台电脑上的 Claude Code、Codex 与 Antigravity 会话。`
- **完整说明:**
  ```text
  Agent Monitor 是一款专为开发者打造的开源自托管多端工作台，帮助你在手机与电脑上统一查看、审批并远程继续每台电脑上的 Claude Code、Codex 与 Antigravity 编程会话。

  核心特性
  • 多电脑统一工作台：配对 Windows、macOS 或 Linux 电脑后，按列表或项目目录聚合全部实时任务，支持一键收起对话流与快速回到顶部。
  • 实时对话流与代码变更：在手机端流畅查看推理过程、终端命令输出、文件读写轨迹以及带行号高亮的 Git Diff 代码差异。
  • 远程审批、继续回复与跨工具转交：在外即可处理单次命令批准与多选提问，支持运行中排入接力队列、附带截图远程发起新任务，或在不同 AI 编程工具间一键接力转交。
  • 官方额度与等值 API 价格折算：直观展示各工具真实剩余额度比例与重置倒计时，同时提供本地去重 Token 统计、缓存命中率、缓存节省金额与公开标准 API 等值折算。
  • 实时更新通知与桌面小组件：支持 2×2、2×4、4×4 桌面小组件及 Android 实时进度通知，长耗时任务完成或待批准时第一时间知晓。
  • 免配置演示模式与五国语言：欢迎页提供一键「体验演示模式」，无需部署服务器即可离线预览完整功能；内置简体中文、English、繁體中文、日本語、한국어 五语自由切换。

  隐私优先 · 纯自托管架构
  无广告、无任何第三方统计或追踪 SDK。所有同步数据仅保存在您自行部署的 HTTPS 个人同步服务中，并支持应用内与网页端一键永久注销并删除账号数据。
  ```

### 3) 繁體中文 (`zh-TW`)

- **應用程式名稱 (19 chars):**
  `Agent Monitor 程式工作台`
- **簡短說明 (53 chars):**
  `即時檢視並遠端接續多台電腦上的 Claude Code、Codex 與 Antigravity 工作階段。`
- **完整說明:**
  ```text
  Agent Monitor 是一款專為開發者打造的開源自託管多端工作台，讓你在手機與桌機上統一檢視、審批並遠端接續每台電腦上的 Claude Code、Codex 與 Antigravity 程式開發對話。

  核心功能
  • 多電腦統一工作台：支援按清單或專案目錄檢視 Windows、macOS 與 Linux 電腦上的即時任務。
  • 即時對話流與程式碼差異：隨時檢視思考推理、終端機指令輸出與 Git Diff 程式碼變更明細。
  • 遠端審批、回覆與跨工具轉交：支援單次操作批准、提問回覆、執行中排入接力佇列、附帶圖片遠端發起新任務，以及跨 AI 工具無縫轉交脈絡。
  • 官方額度與等值 API 價格換算：分欄展示官方真實剩餘額度視窗與重置倒數，並提供本機去重 Token 統計、快取命中率、快取節省費用與等值 API 成本折算。
  • 桌面小工具與即時通知：內建 2×2、2×4、4×4 桌面小工具與即時進度通知；歡迎頁提供免伺服器的「體驗展示模式」，並支援繁體中文、簡體中文、English、日本語、한국어 五語切換。

  隱私優先 · 自託管架構
  零廣告、零第三方追蹤 SDK。所有資料僅儲存於您自行部署的 HTTPS 同步伺服器，隨時可於應用內一鍵永久註銷並刪除帳號資料。
  ```

### 4) 日本語 (`ja-JP`)

- **アプリ名 (24 chars):**
  `Agent Monitor AI開発ワークベンチ`
- **簡単な説明 (62 chars):**
  `複数PCの Claude Code・Codex・Antigravity の進捗確認、承認、リモート返信を一つのアプリで。`
- **詳しい説明:**
  ```text
  Agent Monitor は、複数のコンピュータ上で動作する AI コーディングエージェント（Claude Code、Codex、Antigravity）をスマートフォンからリアルタイムに確認・操作できる、オープンソースのセルフホスト型ワークベンチです。

  主な機能
  • マルチPC統合ワークベンチ：Windows・macOS・Linux のセッションをリストまたはプロジェクト別に一覧表示。
  • リアルタイムストリーム＆コード差分：思考プロセス、ターミナル出力、ファイル変更（Git Diff）を外出先から快適に確認。
  • リモート承認・返信・エージェント引き継ぎ：コマンド実行の1回承認や質問への回答、実行中キューへの追加、新規リモートタスク開始、別ツールへの引き継ぎに対応。
  • 公式クォータ＆API相当額換算：プロバイダ公式の残枠とリセット残り時間に加え、ローカルトークン統計、キャッシュヒット率、キャッシュ節約額、公開API単価での相当額を可視化。
  • ウィジェット＆オフラインデモモード：2×2 / 2×4 / 4×4 ホームウィジェットとライブ進捗通知に対応。サーバー未構築でもすぐ試せる「デモモード」と5言語（日本語・英語・簡体字・繁体字・韓国語）切り替えを搭載。

  プライバシー重視のセルフホスト設計
  広告やサードパーティ製トラッキング SDK は一切含まれません。データはすべてご自身の HTTPS サーバーにのみ保存され、アプリ内からいつでもアカウントとデータを完全削除できます。
  ```

### 5) 한국어 (`ko-KR`)

- **앱 이름 (22 chars):**
  `Agent Monitor AI 워크벤치`
- **간단한 설명 (62 chars):**
  `여러 컴퓨터의 Claude Code, Codex, Antigravity 세션을 실시간 확인하고 원격 제어하세요.`
- **자세한 설명:**
  ```text
  Agent Monitor는 여러 컴퓨터에서 실행 중인 AI 코딩 에이전트(Claude Code, Codex, Antigravity)를 모바일과 데스크톱에서 한눈에 모니터링하고 원격으로 이어갈 수 있는 오픈소스 셀프 호스팅 워크벤치입니다.

  주요 기능
  • 멀티 컴퓨터 통합 워크벤치: Windows, macOS, Linux 컴퓨터의 작업 상태를 목록 또는 프로젝트 폴더별로 실시간 확인합니다.
  • 실시간 대화 스트림 및 코드 변경사항: 추론 과정, 터미널 명령 출력, Git Diff 코드 변경 내역을 깔끔하게 조회합니다.
  • 원격 승인, 후속 지시 및 에이전트 인계: 권한 승인/거부, 질문 답변, 실행 중 대기열 추가, 이미지 첨부 원격 새 작업 시작 및 에이전트 간 컨텍스트 인계를 지원합니다.
  • 공식 한도 및 동등 API 비용 환산: 각 도구의 실시간 잔여 한도와 초기화 카운트다운은 물론, 중복 제거된 로컬 토큰 통계, 캐시 적중률, 캐시 절감액 및 공개 API 요금 기준 환산 가치를 제공합니다.
  • 홈 위젯 및 즉시 체험 가능한 데모 모드: 2×2, 2×4, 4×4 위젯과 실시간 진행 알림을 지원하며, 서버 설정 없이 바로 둘러볼 수 있는 오프라인 데모 모드와 5개 국어(한국어, 영어, 중국어 간체/번체, 일본어) 전환을 제공합니다.

  프라이버시 중심 셀프 호스팅
  광고 및 제3자 추적 SDK가 전혀 없습니다. 모든 데이터는 사용자가 직접 운영하는 HTTPS 서버에만 저장되며, 앱 내에서 언제든 계정과 데이터를 영구 삭제할 수 있습니다.
  ```
