# Google Play Store Listings & Promotional Copy (v2.0.2)

> **Revised 2026-12-18:** "Official Quotas" / 官方额度 / 官方額度 / 公式クォータ / 공식 한도 wording replaced with provider-reported phrasing in all 5 languages (see audit §2.2). All character counts below were recomputed (Unicode code points, as Play Console counts them).

All character counts below are verified against Google Play Console's strict limits (**App Name ≤ 30 chars**, **Short Description ≤ 80 chars**, **Full Description ≤ 4000 chars**, **Release Notes ≤ 500 chars**) and Google Play's **Impersonation / Trademark Nominative Fair-Use** & **Metadata** policies (no superlatives, clear self-hosted architecture disclosure, and explicit independent open-source disclaimer).

---

## Quick Paste Metadata & Asset Mapping

| Field / Asset | Google Play Console Value / Path |
| --- | --- |
| **Package Name** | `com.agentmonitor.live` |
| **Version** | `2.0.2` (`versionCode 202`, `targetSdk 36`, `minSdk 26`) |
| **Category** | Tools (`工具`) or Productivity (`效率`) |
| **Content Rating** | Tools / Utility — Everyone (IARC 3+), No Ads, No In-App Purchases |
| **Support Email** | `monitor_support@makabaka.dev` |
| **Website** | `https://makabaka-zxh.github.io/agent-monitor/` |
| **Privacy Policy URL** | `https://makabaka-zxh.github.io/agent-monitor/privacy.html` |
| **Account Deletion URL** | `https://makabaka-zxh.github.io/agent-monitor/account-deletion.html` |
| **App Icon (512×512 PNG)** | `store/google-play/icon-512.png` |
| **Feature Graphic (`zh-CN`, 1024×500)** | `store/google-play/feature-graphic-zh-CN.png` |
| **Feature Graphic (`en-US` / Default, 1024×500)** | `store/google-play/feature-graphic-en-US.png` (`feature-graphic.png`) |
| **Phone Screenshots (`zh-CN`, 8× 1080×1920)** | `store/google-play/screenshots/zh-CN/01-workbench.png` … `08-scan-setup.png` |
| **Phone Screenshots (`en-US`, 8× 1080×1920)** | `store/google-play/screenshots/en-US/01-workbench.png` … `08-scan-setup.png` |
| **Promo Video (`zh-CN`, 16:9 1920×1080 MP4)** | `store/google-play/video/promo-video-zh-CN.mp4` (Upload to YouTube as Public/Unlisted & paste URL) |
| **Promo Video (`en-US`, 16:9 1920×1080 MP4)** | `store/google-play/video/promo-video-en-US.mp4` (Upload to YouTube as Public/Unlisted & paste URL) |

---

## 1. 简体中文 (`zh-CN`)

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

---

## 2. English (`en-US`)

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

---

## 3. 繁體中文 (`zh-TW`)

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

---

## 4. 日本語 (`ja-JP`)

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

---

## 5. 한국어 (`ko-KR`)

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
