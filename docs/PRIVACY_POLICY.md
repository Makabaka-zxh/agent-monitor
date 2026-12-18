# Agent Monitor: AI Code Hub (Monitor) Privacy Policy / 隐私政策

**App / 应用:** Agent Monitor: AI Code Hub (shown on device as *Monitor*, package `com.agentmonitor.live`)
**Developer / 开发者:** Makabaka
**Effective & Last Updated / 生效与更新日期:** December 18, 2026 / 2026 年 12 月 18 日
**Contact / 联系方式:** monitor_support@makabaka.dev

Available Languages / 多语言版本:
- [简体中文](#简体中文)
- [English](#english)
- [繁體中文](#繁體中文)
- [日本語](#日本語)
- [한국어](#한국어)

> Web versions:
> - Privacy Policy: `https://makabaka-zxh.github.io/agent-monitor/privacy.html` (supports `?lang=zh-CN|en|zh-TW|ja|ko`). Every self-hosted hub also serves a copy at `https://<your-server>/privacy.html`.
> - Account & Data Deletion info: `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html`. This is a static page that does not delete anything. Deletion is done in-app or at `https://<your-server>/account-deletion.html` on your own server.

---

## 简体中文

本政策适用于开发者 **Makabaka** 在 Google Play 发布的 **Agent Monitor: AI Code Hub**（设备上显示名称为 **Monitor**，包名 `com.agentmonitor.live`）及其桌面端与 Web 工作台。

### 1. 核心原则：自托管，开发者不收集数据
Monitor 是一款开源的自托管 AI 编程代理（Codex、Claude Code、Antigravity）状态同步与远程协作工具。Makabaka **不运营任何中心化服务器，不持有任何用户账号或任务数据**。您的数据仅在您的设备与您自行部署的 HTTPS 同步服务之间传输与存储（第 4 节列出的、由您主动触发的第三方请求除外）。

### 2. 我们处理的数据范围
以下数据仅发送至并保存在**您自己部署的服务器**上，Makabaka 无法访问：
- **账号凭证**：您在自建服务器上创建的用户名与加盐哈希密码（scrypt）。
- **可选昵称/显示名称与头像**：仅当您主动设置时保存；头像在本机裁剪后上传。
- **设备访问令牌与读取器 ID**：用于连接电脑与移动端的随机设备访问令牌、读取器 ID（reader ID）及设备名称。
- **任务回复、新任务指令与语音转写文本**：您在应用内输入的回复内容、新建任务指令，以及通过语音输入转写得到的文字；可选附带的截图（最多 3 张，上传前在本机自动剥离 EXIF 元数据）。
- **编程会话元数据与可选输出流**：已配对电脑上的任务标题、运行状态、工具名称、Token 消耗统计；仅在您主动开启「结果同步」后，才会同步对话流摘要、代码差异与引用交付物。
- **可选 Google 登录关联（OAuth）**：仅当您的自建服务器启用了 Google 登录、且您主动点击「连接 Google 账号」时，您的服务器会通过 Google OAuth 保存所关联 Google 账号的唯一标识与邮箱地址，用于登录验证。您可随时解除关联。
- **绝不收集第三方 AI 密钥**：本应用绝不读取、上传或存储您的 OpenAI、Anthropic 或 Google AI 原始 API Key 与登录 Cookie。

### 3. 设备权限用途声明（Android）
- **相机权限 (`CAMERA`)**：仅在您主动点击「扫一扫」扫描电脑配对或登录二维码时在本机实时识别条码；首次调用前会展示显著权限用途说明，不拍摄、不存储、不上传任何照片或视频。
- **通知与前台数据同步服务 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**：仅在您主动对某个进行中任务开启「实况通知跟踪」或启用额度提醒时运行；通知栏提供一键「停止」按钮，任务结束、点击停止或系统超时后立即退出。
- **相册/图片选择（仅用户主动触发）**：仅在您在回复框中主动附带截图或更换头像时，通过系统图片选择器读取所选图片。
- **语音输入（仅用户主动触发）**：语音输入由设备的系统语音识别服务完成。Monitor 不录制、不保存、不上传任何音频，只接收识别后的文字；音频由您设备上的系统语音服务提供方按其隐私政策处理。

### 4. 第三方网络请求、广告与分析
Monitor **不包含任何广告 SDK、第三方行为分析 SDK 或崩溃遥测上传**。我们不会向任何第三方出售、共享或传输您的个人数据。数据传输全程要求 HTTPS/TLS 加密。仅在您主动使用以下可选功能时，您的设备会直接连接相应第三方（对方可看到您的 IP 地址等常规网络请求信息）：
- **Bing 每日壁纸**：开启后，应用向 `https://www.bing.com` 发起不带 Cookie、不带账号或设备标识的公开图片请求。
- **GitHub 链接**：点击「帮助与反馈」或开源仓库链接时，会在浏览器中打开 `github.com` 页面。
- **Google 登录**：仅在您的服务器启用并由您主动关联时，在 Google 页面完成 OAuth 授权。
- **系统语音识别服务**：见上文第 3 节。

### 5. 数据保留与删除
所有同步数据均保存在您自建服务器的 SQLite 数据库中；本机仅在系统私有存储中保存登录凭证与缓存。**退出登录或卸载应用时，本机保存的凭证与缓存数据会被清除。** 您可随时通过以下任一方式永久注销并清除账号及全部关联数据（不可撤销）：
- **应用内删除**：打开 Monitor（Android / Windows / macOS / Web）→ **「我的 → 注销并删除账号」** 并确认。
- **您服务器上的网页删除**：在浏览器访问 `https://<您的服务器>/account-deletion.html`，登录后完成永久删除。

如只想删除部分数据（移除已配对电脑、清除已同步任务记录、移除头像、关闭结果同步），请参阅账号与数据删除说明页。

### 6. 儿童隐私
**本应用不面向 18 岁以下未成年人。** 本应用是面向开发者的工具，我们不会有意处理 18 岁以下未成年人的个人信息。

### 7. 开源透明、政策更新与联系方式
Monitor 遵循 MIT 开源许可证公开全部客户端与服务端源代码。本政策如有更新，将在此公布并更新上方日期。如有隐私相关疑问，请发送邮件至 monitor_support@makabaka.dev，或通过项目开源仓库 Issues 联系开发者 Makabaka。

---

## English

This policy covers **Agent Monitor: AI Code Hub** (shown on your device as **Monitor**, package `com.agentmonitor.live`), published on Google Play by the developer **Makabaka**, together with its desktop and web clients.

### 1. Core Principle: Self-Hosted, No Developer Data Collection
Monitor is an open-source, self-hosted companion for monitoring and continuing AI coding sessions (Codex, Claude Code, Antigravity). Makabaka **operates no centralized server and holds no user accounts or task data**. Your data travels only between your devices and the HTTPS sync server you deploy and control, except for the optional third-party requests you trigger yourself, listed in Section 4.

### 2. Data Processed by Your Self-Hosted Server
The following data is sent to and stored only on **your own server**. Makabaka cannot access it:
- **Account Credentials**: Your username and salted `scrypt` password hash.
- **Optional Nickname / Display Name & Avatar**: Stored only if you set them. The avatar is cropped on-device before upload.
- **Device Access Tokens & Reader IDs**: Random scoped device access tokens, reader IDs and device names used to connect your computers and mobile devices.
- **Task Replies, New-Task Prompts & Dictated Text**: Replies you write, new-task instructions and text produced by voice dictation, plus optional screenshot attachments (up to 3; EXIF metadata is stripped on-device before upload).
- **Coding Session Metadata & Opt-In Output**: Task titles, execution status, tool type and local token usage metrics from paired computers. Conversation streams, code diffs and referenced files sync only when you explicitly enable Output Sync.
- **Optional Google Sign-In Linking (OAuth)**: Only if your self-hosted server has Google Sign-In enabled and you tap "Connect Google Account". Your server then stores the linked Google account's unique ID and email address through Google OAuth to verify sign-in. You can unlink at any time.
- **No AI Provider Secrets**: Monitor never reads, uploads or stores your raw OpenAI, Anthropic or Google AI API keys or provider session cookies.

### 3. Device Permissions (Android)
- **Camera (`CAMERA`)**: Used only on-device when you tap **Scan QR** to pair a computer or approve a desktop sign-in. A prominent disclosure dialog appears before the permission request. No photos or videos are captured, saved or uploaded.
- **Notifications & Foreground Data Sync (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**: Runs only when you start Live Tracking on an active task or enable quota alerts. The notification has a one-tap Stop action. The service stops when the task ends, when you tap Stop, or when Android's foreground service timeout fires.
- **System Photo Picker**: Used only when you attach an image to a task reply or change your profile avatar.
- **Voice Input**: Dictation is handled by your device's system speech recognizer. Monitor does not record, store or upload audio and receives only the recognized text. Audio is processed by your device's speech service provider under its own privacy policy.

### 4. Third-Party Network Requests, Ads & Analytics
Monitor contains **no advertising SDKs, no third-party analytics trackers and no background telemetry**. No user data is sold or shared with third parties. All client connections use HTTPS/TLS. Your device contacts a third party directly only when you use one of these optional features. That party can see ordinary request information such as your IP address:
- **Bing Daily Wallpaper**: If enabled, the app fetches the public daily image from `https://www.bing.com` without cookies, account or device identifiers.
- **GitHub Links**: Tapping Help & Feedback or the open-source repository link opens `github.com` in your browser.
- **Google Sign-In**: Only when your server enables it and you choose to link, OAuth authorization happens on Google's pages.
- **System Speech Recognition**: See Section 3.

### 5. Data Retention & Deletion
Synced data is stored in your self-hosted server's SQLite database. The device keeps only sign-in credentials and caches in app-private storage. **These local credentials and caches are cleared when you log out or uninstall the app.** You can permanently and irreversibly delete your account and all associated data at any time:
- **In-App Deletion**: Open **Account → Delete Account & Data** on Android, Web, Windows or macOS and confirm.
- **Web Deletion on Your Server**: Visit `https://<your-server>/account-deletion.html`, sign in and confirm permanent deletion.

To delete only some data (remove a paired computer, clear synced task history, remove your avatar or turn off Output Sync), see the Account & Data Deletion page.

### 6. Children
**This app is not directed to children under 18.** It is a developer tool, and we do not knowingly process personal information of anyone under 18.

### 7. Open Source, Policy Changes & Contact
Monitor is open-source software licensed under the MIT License. If this policy changes, the updated version will be posted here with a new date above. For privacy questions, contact the developer Makabaka at monitor_support@makabaka.dev or through the open-source repository's issue tracker.

---

## 繁體中文

本政策適用於開發者 **Makabaka** 於 Google Play 發布的 **Agent Monitor: AI Code Hub**（裝置上顯示名稱為 **Monitor**，套件名稱 `com.agentmonitor.live`）及其桌面端與 Web 工作台。

### 1. 核心原則：自託管架構，開發者不收集資料
Monitor 為開源的自託管 AI 程式設計代理（Codex、Claude Code、Antigravity）進度同步與遠端協作工具。Makabaka **不營運任何中心化伺服器，也不持有任何使用者帳號或任務資料**。所有資料僅在您的裝置與您自行部署的 HTTPS 伺服器之間加密傳輸（第 4 節所列、由您主動觸發的第三方請求除外）。

### 2. 資料處理範圍
以下資料僅傳送並儲存於**您自行部署的伺服器**，Makabaka 無法存取：
- **帳號憑證**：您在自建伺服器建立的使用者名稱與加鹽雜湊密碼（scrypt）。
- **選填暱稱/顯示名稱與頭像**：僅在您主動設定時儲存；頭像於本機裁切後上傳。
- **裝置存取權杖與讀取器 ID**：用於連接電腦與行動裝置的隨機裝置存取權杖、讀取器 ID（reader ID）及裝置名稱。
- **任務回覆、新任務指令與語音轉寫文字**：您在應用程式內輸入的回覆、新建任務指令，以及透過語音輸入轉寫的文字；選擇附帶的截圖（最多 3 張，上傳前於本機自動移除 EXIF 中繼資料）。
- **任務狀態與選用輸出同步**：已配對電腦上的任務標題、執行狀態與 Token 統計；僅在您主動開啟「結果同步」時，才會同步對話流、程式碼差異與交付檔案。
- **選用 Google 登入綁定（OAuth）**：僅當您的自建伺服器啟用 Google 登入，且您主動點擊「連接 Google 帳號」時，您的伺服器會透過 Google OAuth 儲存所綁定 Google 帳號的唯一識別碼與電子郵件地址，用於登入驗證。您可隨時解除綁定。
- **絕不擷取 AI 服務金鑰**：Monitor 絕不讀取或上傳您的 OpenAI、Anthropic 或 Google AI API 金鑰與登入憑證。

### 3. 裝置權限用途說明（Android）
- **相機權限 (`CAMERA`)**：僅在您主動點擊「掃一掃」配對電腦或掃碼登入時於本機辨識 QR Code，不儲存或上傳任何影像。
- **通知與前景資料同步 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**：僅在您主動對任務開啟「實況通知追蹤」或額度提醒時運作，可隨時於通知列一鍵停止，任務結束或系統逾時後自動關閉。
- **相簿/圖片選擇（僅使用者主動觸發）**：僅在您於回覆框附帶截圖或更換頭像時，透過系統圖片選擇器讀取所選圖片。
- **語音輸入（僅使用者主動觸發）**：語音輸入由裝置的系統語音辨識服務完成。Monitor 不錄製、不儲存、不上傳任何音訊，只接收辨識後的文字；音訊由您裝置上的系統語音服務提供者依其隱私權政策處理。

### 4. 第三方網路請求、廣告與追蹤
Monitor **不含任何廣告 SDK、第三方分析追蹤器或遙測上傳機制**，亦不會將任何資料出售或分享予第三方。所有遠端連線均強制使用 HTTPS/TLS 加密。僅在您主動使用以下選用功能時，您的裝置會直接連線至相應第三方（對方可看到您的 IP 位址等一般網路請求資訊）：
- **Bing 每日桌布**：開啟後，應用程式向 `https://www.bing.com` 發出不帶 Cookie、不帶帳號或裝置識別碼的公開圖片請求。
- **GitHub 連結**：點擊「說明與回饋」或開源儲存庫連結時，會在瀏覽器中開啟 `github.com` 頁面。
- **Google 登入**：僅在您的伺服器啟用且由您主動綁定時，於 Google 頁面完成 OAuth 授權。
- **系統語音辨識服務**：見上文第 3 節。

### 5. 資料保留與刪除
同步資料儲存於您自建伺服器的 SQLite 資料庫；本機僅在系統私有儲存空間保存登入憑證與快取。**登出或解除安裝應用程式時，本機保存的憑證與快取資料會被清除。** 您可隨時於應用程式內 **「我的 → 註銷並刪除帳號」**，或在瀏覽器造訪 `https://<您的伺服器>/account-deletion.html`，永久清除帳號、已配對電腦、歷史對話與 Token 統計記錄。

如只想刪除部分資料（移除已配對電腦、清除已同步任務記錄、移除頭像、關閉結果同步），請參閱帳號與資料刪除說明頁。

### 6. 兒童隱私
**本應用程式不以 18 歲以下未成年人為對象。** 本應用程式是供開發者使用的工具，我們不會在知情的情況下處理 18 歲以下未成年人的個人資料。

### 7. 開源透明、政策更新與聯絡方式
Monitor 依 MIT 開源授權公開全部用戶端與伺服器端原始碼。本政策如有更新，將公布於此並更新上方日期。如有隱私相關疑問，請寄信至 monitor_support@makabaka.dev，或透過開源儲存庫 Issues 聯絡開發者 Makabaka。

---

## 日本語

本ポリシーは、開発者 **Makabaka** が Google Play で公開する **Agent Monitor: AI Code Hub**（端末上の表示名は **Monitor**、パッケージ名 `com.agentmonitor.live`）と、そのデスクトップ版・Web ワークベンチに適用されます。

### 1. 基本方針：セルフホスト型・開発者によるデータ収集なし
Monitor は AI コーディングエージェント（Codex、Claude Code、Antigravity）向けのオープンソース・セルフホスト同期ツールです。Makabaka は**中央サーバーを運用しておらず、ユーザーアカウントやタスクデータを一切保持しません**。すべてのデータはお客様の端末とご自身で運用する HTTPS サーバーの間でのみ暗号化通信されます（第4項に記載する、お客様自身が操作した場合の第三者への通信を除きます）。

### 2. 取り扱うデータ
以下のデータは**お客様ご自身のサーバー**にのみ送信・保存され、Makabaka はアクセスできません：
- **アカウント認証情報**：セルフホストサーバー上のユーザー名とソルト付きパスワードハッシュ（scrypt）。
- **任意のニックネーム（表示名）とアバター**：お客様が設定した場合のみ保存されます。アバターは端末内でトリミングしてからアップロードされます。
- **端末アクセストークンとリーダー ID**：PC とモバイル端末を接続するためのランダムな端末アクセストークン、リーダー ID（reader ID）、端末名。
- **タスクへの返信・新規タスク指示・音声入力テキスト**：アプリで入力した返信、新規タスクの指示、音声入力で変換されたテキスト、および任意で添付するスクリーンショット（最大3枚、アップロード前に端末内で EXIF メタデータを削除）。
- **セッション状態と任意の出力同期**：接続済み PC のタスク名、実行状態、トークン消費統計。会話ストリームやコード差分は「結果の同期」を有効にした場合のみ同期されます。
- **任意の Google ログイン連携（OAuth）**：セルフホストサーバーで Google ログインが有効になっており、お客様が「Google アカウントを連携」をタップした場合のみ、サーバーが Google OAuth を通じて連携した Google アカウントの固有 ID とメールアドレスをログイン認証のために保存します。連携はいつでも解除できます。
- **AI プロバイダ秘密鍵の非取得**：OpenAI・Anthropic・Google 等の API キーや認証 Cookie を読み取り・送信することは一切ありません。

### 3. 端末権限の利用目的（Android）
- **カメラ権限 (`CAMERA`)**：「QRスキャン」をタップして PC ペアリングやログインを行う際、端末内での QR コード認識にのみ使用します。画像や動画の保存・送信は一切行いません。
- **通知およびフォアグラウンド同期 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**：進行中タスクの「ライブ追跡通知」またはクォータ通知を有効にした際のみ動作し、通知からいつでも停止できます。タスク終了またはシステムのタイムアウト時にも自動停止します。
- **システム写真選択ツール（ユーザー操作時のみ）**：返信にスクリーンショットを添付する場合、またはアバターを変更する場合にのみ、選択した画像を読み込みます。
- **音声入力（ユーザー操作時のみ）**：音声入力は端末のシステム音声認識サービスが処理します。Monitor は音声を録音・保存・送信せず、認識結果のテキストのみを受け取ります。音声は端末の音声サービス提供者が各自のプライバシーポリシーに基づいて処理します。

### 4. 第三者への通信・広告・解析
Monitor には**広告 SDK、サードパーティ解析 SDK、外部テレメトリ送信は一切含まれません**。お客様のデータを第三者に販売・共有することはありません。すべてのリモート通信は HTTPS/TLS で保護されます。以下の任意機能をお客様が利用した場合に限り、端末が該当する第三者へ直接接続します（接続先には IP アドレスなど通常の通信情報が伝わります）：
- **Bing 日替わり壁紙**：有効にすると、Cookie やアカウント・端末識別子を含まない公開画像リクエストを `https://www.bing.com` に送信します。
- **GitHub リンク**：「ヘルプとフィードバック」やオープンソースリポジトリのリンクをタップすると、ブラウザで `github.com` を開きます。
- **Google ログイン**：サーバーで有効になっており、お客様が連携を選んだ場合のみ、Google のページで OAuth 認可を行います。
- **システム音声認識サービス**：第3項を参照してください。

### 5. データの保持と削除
同期データはセルフホストサーバーの SQLite データベースに保存されます。端末にはログイン認証情報とキャッシュのみがアプリ専用領域に保存され、**ログアウトまたはアプリのアンインストール時に消去されます**。アプリ内の **「アカウント → アカウントとデータを完全削除」**、またはブラウザで `https://<お客様のサーバー>/account-deletion.html` にアクセスして、いつでもアカウントおよび全関連データを永久に削除できます。

データの一部のみを削除したい場合（接続済み PC の削除、同期済みタスク履歴の消去、アバターの削除、結果の同期の無効化）は、アカウントとデータの削除ページをご覧ください。

### 6. 未成年者について
**本アプリは 18 歳未満の方を対象としていません。** 本アプリは開発者向けツールであり、18 歳未満の方の個人情報を故意に取り扱うことはありません。

### 7. オープンソース・ポリシーの変更・お問い合わせ
Monitor は MIT ライセンスのもとでクライアントとサーバーのソースコードをすべて公開しています。本ポリシーを変更する場合は、ここに掲載し上記の日付を更新します。プライバシーに関するお問い合わせは、開発者 Makabaka（monitor_support@makabaka.dev）またはオープンソースリポジトリの Issues までご連絡ください。

---

## 한국어

이 방침은 개발자 **Makabaka**가 Google Play에 게시한 **Agent Monitor: AI Code Hub**(기기에 표시되는 이름 **Monitor**, 패키지 `com.agentmonitor.live`)와 데스크톱 및 Web 클라이언트에 적용됩니다.

### 1. 핵심 원칙: 셀프 호스팅, 개발자는 데이터를 수집하지 않습니다
Monitor는 AI 코딩 에이전트(Codex, Claude Code, Antigravity)를 위한 오픈소스 셀프 호스팅 모니터링 및 원격 협업 도구입니다. Makabaka는 **중앙 서버를 운영하지 않으며 사용자 계정이나 작업 데이터를 보관하지 않습니다**. 모든 데이터는 사용자의 기기와 직접 배포한 HTTPS 서버 사이에서만 암호화되어 전송됩니다(4항에 나열된, 사용자가 직접 실행한 제3자 요청은 예외).

### 2. 처리되는 데이터 항목
다음 데이터는 **사용자 본인의 서버**로만 전송·저장되며 Makabaka는 접근할 수 없습니다:
- **계정 인증 정보**: 셀프 호스팅 서버에 생성한 사용자 이름과 솔트 해시 비밀번호(scrypt).
- **선택적 닉네임(표시 이름) 및 프로필 사진**: 사용자가 직접 설정한 경우에만 저장됩니다. 프로필 사진은 기기에서 자른 뒤 업로드됩니다.
- **기기 액세스 토큰 및 리더 ID**: 컴퓨터와 모바일 기기를 연결하는 데 쓰이는 무작위 기기 액세스 토큰, 리더 ID(reader ID) 및 기기 이름.
- **작업 답장, 새 작업 지시 및 음성 입력 텍스트**: 앱에서 입력한 답장, 새 작업 지시, 음성 입력으로 변환된 텍스트, 그리고 선택적으로 첨부하는 스크린샷(최대 3장, 업로드 전 기기에서 EXIF 메타데이터 제거).
- **작업 메타데이터 및 선택적 출력 동기화**: 연결된 컴퓨터의 작업 제목, 실행 상태 및 토큰 통계. 대화 스트림과 코드 변경사항은 '결과 동기화'를 켠 경우에만 동기화됩니다.
- **선택적 Google 로그인 연결(OAuth)**: 셀프 호스팅 서버에서 Google 로그인이 활성화되어 있고 사용자가 'Google 계정 연결'을 누른 경우에만, 서버가 Google OAuth를 통해 연결된 Google 계정의 고유 ID와 이메일 주소를 로그인 확인용으로 저장합니다. 연결은 언제든지 해제할 수 있습니다.
- **AI API 키 미수집**: OpenAI, Anthropic, Google 등의 원본 API 키나 로그인 쿠키를 절대 읽거나 전송하지 않습니다.

### 3. 기기 권한 안내(Android)
- **카메라 권한 (`CAMERA`)**: 사용자가 'QR 스캔'을 눌러 컴퓨터를 페어링하거나 로그인할 때 기기 내에서 QR 코드를 인식하는 용도로만 사용되며, 사진이나 영상을 저장하거나 전송하지 않습니다.
- **알림 및 포그라운드 동기화 (`POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_DATA_SYNC`)**: 사용자가 작업의 '실시간 추적 알림' 또는 한도 알림을 직접 켠 경우에만 실행되며, 알림창에서 언제든 중지할 수 있고 작업 종료 또는 시스템 시간 제한 시 자동으로 중지됩니다.
- **시스템 사진 선택기(사용자 실행 시에만)**: 답장에 스크린샷을 첨부하거나 프로필 사진을 바꿀 때만 선택한 이미지를 읽습니다.
- **음성 입력(사용자 실행 시에만)**: 음성 입력은 기기의 시스템 음성 인식 서비스가 처리합니다. Monitor는 오디오를 녹음·저장·전송하지 않으며 인식된 텍스트만 받습니다. 오디오는 기기의 음성 서비스 제공업체가 자체 개인정보처리방침에 따라 처리합니다.

### 4. 제3자 네트워크 요청, 광고 및 분석
Monitor에는 **광고 SDK, 제3자 분석 추적기, 원격 측정 데이터 전송 기능이 전혀 포함되어 있지 않습니다**. 사용자 데이터를 제3자에게 판매하거나 공유하지 않으며, 모든 원격 통신은 HTTPS/TLS 암호화를 사용합니다. 사용자가 아래 선택 기능을 직접 사용할 때만 기기가 해당 제3자에 직접 연결됩니다(상대방은 IP 주소 등 일반적인 요청 정보를 볼 수 있습니다):
- **Bing 오늘의 배경화면**: 켜면 쿠키, 계정 또는 기기 식별자 없이 `https://www.bing.com`에 공개 이미지를 요청합니다.
- **GitHub 링크**: '도움말 및 피드백' 또는 오픈소스 저장소 링크를 누르면 브라우저에서 `github.com`이 열립니다.
- **Google 로그인**: 서버에서 활성화되어 있고 사용자가 연결을 선택한 경우에만 Google 페이지에서 OAuth 인증을 진행합니다.
- **시스템 음성 인식 서비스**: 3항을 참고하세요.

### 5. 데이터 보관 및 삭제
동기화된 데이터는 셀프 호스팅 서버의 SQLite 데이터베이스에 저장됩니다. 기기에는 로그인 인증 정보와 캐시만 앱 전용 저장소에 보관되며, **로그아웃하거나 앱을 삭제하면 지워집니다**. 앱 내 **'계정 → 계정 및 데이터 영구 삭제'** 메뉴 또는 브라우저에서 `https://<사용자 서버>/account-deletion.html`을 열어 언제든지 계정, 연결된 컴퓨터, 대화 기록 및 토큰 통계를 영구 삭제할 수 있습니다.

일부 데이터만 삭제하려면(연결된 컴퓨터 제거, 동기화된 작업 기록 삭제, 프로필 사진 제거, 결과 동기화 끄기) 계정 및 데이터 삭제 안내 페이지를 참고하세요.

### 6. 아동 개인정보
**이 앱은 18세 미만 아동·청소년을 대상으로 하지 않습니다.** 이 앱은 개발자용 도구이며, 18세 미만의 개인정보를 고의로 처리하지 않습니다.

### 7. 오픈소스, 방침 변경 및 문의
Monitor는 MIT 라이선스로 클라이언트와 서버 소스 코드를 모두 공개합니다. 이 방침이 변경되면 여기에 게시하고 위의 날짜를 업데이트합니다. 개인정보 관련 문의는 개발자 Makabaka(monitor_support@makabaka.dev) 또는 오픈소스 저장소의 Issues로 연락해 주세요.
