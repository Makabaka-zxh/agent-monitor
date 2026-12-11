# Agent Monitor Privacy Policy / 隐私政策

**Effective Date / 生效日期:** 2026-12-10

Available Languages / 多语言版本:
- [简体中文](#简体中文)
- [English](#english)
- [繁體中文](#繁體中文)
- [日本語](#日本語)
- [한국어](#한국어)

> Live Web Endpoints (built into every self-hosted Agent Monitor hub):
> - Privacy Policy: `https://<your-hub-domain>/privacy.html` (supports `?lang=zh-CN|en|zh-TW|ja|ko`)
> - Account & Data Deletion: `https://<your-hub-domain>/account-deletion.html`

---

## 简体中文

### 1. 自托管架构与零第三方追踪
Agent Monitor 是一款开源、自托管的多电脑 AI 编程代理工作台（支持 Claude Code、Codex 与 Antigravity）。应用**不运营任何开发者中心化云端分析服务**，**不接入任何第三方广告、统计或跨应用追踪 SDK**。所有任务状态、实时对话流与本地 Token 统计仅传输并保存在您自己部署并控制的 HTTPS 同步服务（Hub）上。

### 2. 数据处理与存储
- **账号与身份信息**：您自建服务上的用户名、昵称、裁剪后的头像及密码哈希（Argon2/PBKDF2）仅保存在您的自建服务 SQLite 数据库中；客户端访问令牌通过系统级安全凭据库加密保存（Android Encrypted/Private Storage、Windows DPAPI、macOS Keychain、Web HttpOnly Cookie）。
- **任务与用量同步**：仅按您在电脑端采集器显式授予的同步范围（仅状态 / 结果与文件 / 结果、文件与远程回复）同步会话摘要、代码差异与本地去重 Token 计数，绝不读取或同步 AI 工具本身的账号密码。
- **可选壁纸取色**：若您主动开启「Bing 每日壁纸」，客户端仅向 `https://www.bing.com` 发起不带 Cookie 的公开图片请求，不附带任何账号或设备标识。

### 3. 权限使用说明（Android）
- **相机权限 (`android.permission.CAMERA`)**：仅在您主动点击「扫一扫」配对电脑或扫码登录时用于本地实时识别二维码；首次调用前会展示显著权限用途说明，绝不拍摄、存储或上传任何照片与视频。
- **通知与前台数据同步服务 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**：仅在您于任务详情页主动点击「开启追踪」并选择时长后启动，用于在锁屏及系统实时更新通知（Android Live Updates / 小米超级岛）持续同步长耗时 AI 任务进度；通知栏提供一键「停止」按钮，任务完成或超时后立即自动停止服务。

### 4. 账号与数据永久删除
您可以随时一键永久删除自建服务上的账号、所有已配对电脑、会话记录、Token 统计账本及客户端本地凭据（不可撤销）：
- **应用内删除**：在 Android、Web、Windows 或 macOS 客户端进入 **「我的 → 注销并删除账号」** 并确认。
- **网页端删除**：在浏览器访问您自建服务的 `https://<您的服务域名>/account-deletion.html`，登录后点击永久删除按钮。

---

## English

### 1. Self-Hosted Architecture & Zero Third-Party Tracking
Agent Monitor is an open-source, self-hosted workbench for monitoring and continuing AI coding sessions (Claude Code, Codex, and Antigravity) across your computers. **We do not operate any centralized developer telemetry cloud, and the app contains zero advertising, analytics, or tracking SDKs.** All data stays strictly between your devices and the HTTPS sync server (Hub) that you deploy and control.

### 2. Data Processing & Storage
- **Account & Credentials**: Your username, display name, cropped avatar, and salted password hash exist solely in your self-hosted server's SQLite database. Client session tokens are stored in OS-protected credential storage (Android private storage, Windows DPAPI, macOS Keychain, or Web `HttpOnly` cookies) isolated per server origin.
- **Task & Usage Data**: Depending on the sync scope you explicitly enable on each computer (`Status Only`, `Results & Files`, or `Results, Files & Replies`), your paired computers sync session statuses, live streams, code diffs, and deduplicated Token counts to your server. AI provider login credentials are never read or transmitted.
- **Optional Wallpaper**: If you explicitly enable Bing Daily Wallpaper, the app fetches the public daily image metadata and JPEG from `https://www.bing.com` without cookies or user identifiers.

### 3. Device Permissions (Android)
- **Camera (`android.permission.CAMERA`)**: Used strictly on-device when you tap **Scan QR** to pair a computer or approve desktop sign-in. A Prominent Disclosure dialog is presented prior to requesting permission. No photos or videos are captured, saved, or uploaded.
- **Notifications & Foreground Data Sync (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**: Activated strictly when you manually tap **Track Live** on an active task so live agent progress and approval prompts stay updated on your lock screen / Android Live Updates surface. You can stop tracking at any time from the notification or in-app, and the service terminates automatically when the task finishes or reaches Android's foreground service timeout.

### 4. Account & Data Deletion
You can permanently delete your account, all paired computer records, task streams, usage ledgers, and active tokens at any time:
- **In-App Deletion**: Open **Account -> Delete Account & Data** on Android, Web, Windows, or macOS and confirm permanent deletion.
- **Web Deletion Portal**: Visit `https://<your-server-domain>/account-deletion.html` in any browser to authenticate and permanently wipe your account and server data.

---

## 繁體中文

### 1. 自託管架構與零第三方追蹤
Agent Monitor 為開源、自託管的多電腦 AI 程式代理工作台（支援 Claude Code、Codex 與 Antigravity）。本應用**不設有任何開發者中心化雲端伺服器，亦不包含任何第三方廣告、分析或跨應用追蹤 SDK**。所有資料僅傳輸並儲存於您自行部署與掌控的 HTTPS 同步伺服器。

### 2. 權限與資料保護
- **相機權限 (`CAMERA`)**：僅在您主動點擊「掃一掃」配對電腦或掃碼登入時於本機辨識 QR Code，不儲存或上傳任何影像。
- **通知與前景同步服務 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**：僅在您主動點擊「開啟追蹤」時啟動即時進度通知，可隨時於通知列一鍵停止，任務結束後自動關閉。
- **帳號與資料永久刪除**：您可隨時於應用程式內前往 **「我的 → 註銷並刪除帳號」**，或透過瀏覽器造訪自建伺服器的 `/account-deletion.html` 頁面，一鍵永久刪除帳號、已配對電腦、歷史對話與 Token 統計記錄。

---

## 日本語

### 1. セルフホスト設計とサードパーティ追跡ゼロ
Agent Monitor は、複数の PC 上で動作する Claude Code・Codex・Antigravity を一元管理するオープンソースのセルフホスト型ワークベンチです。**開発者が運用する外部クラウドへのテレメトリ送信は一切なく、広告 SDK や解析 SDK も一切含まれていません。** すべてのデータはご自身が構築・管理する HTTPS サーバーにのみ保存されます。

### 2. 権限とアカウント削除
- **カメラ権限 (`CAMERA`)**：「QRスキャン」をタップして PC ペアリングやログインを行う際、端末内での QR コード認識にのみ使用します。画像や動画の保存・送信は一切行いません。
- **通知およびフォアグラウンド同期 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**：ユーザーが明示的に「ライブ追跡を開始」を選択したタスクのリアルタイム進捗通知にのみ使用され、通知からいつでも即座に停止できます。
- **アカウントとデータの完全削除**：アプリ内の **「アカウント → アカウントとデータを完全削除」**、またはセルフホストサーバーの `/account-deletion.html` から、アカウント・接続済み PC・履歴・トークン統計をいつでも完全に削除できます。

---

## 한국어

### 1. 셀프 호스팅 아키텍처 및 제3자 추적 제로
Agent Monitor는 여러 컴퓨터의 Claude Code, Codex, Antigravity 세션을 확인하고 제어하는 오픈소스 셀프 호스팅 워크벤치입니다. **개발자가 운영하는 외부 수집 서버가 없으며, 광고·분석·추적 SDK를 일절 포함하지 않습니다.** 모든 데이터는 사용자가 직접 배포하고 제어하는 HTTPS 동기화 서버에만 저장됩니다.

### 2. 권한 사용 및 계정 영구 삭제
- **카메라 권한 (`CAMERA`)**: 사용자가 'QR 스캔'을 눌러 컴퓨터를 페어링하거나 로그인할 때 기기 내에서 QR 코드를 인식하는 용도로만 사용되며, 사진이나 영상을 저장하거나 전송하지 않습니다.
- **알림 및 포그라운드 동기화 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**: 사용자가 활성 작업에서 직접 '실시간 추적 켜기'를 선택한 경우에만 실행되며, 알림창에서 언제든 즉시 중지할 수 있고 작업 종료 시 자동 해제됩니다.
- **계정 및 데이터 영구 삭제**: 앱 내 **'계정 → 계정 및 데이터 영구 삭제'** 메뉴 또는 셀프 호스팅 서버의 `/account-deletion.html` 웹페이지에서 계정, 연결된 컴퓨터, 대화 기록 및 토큰 통계를 언제든지 영구적으로 삭제할 수 있습니다.
