package com.agentmonitor.live;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.LocaleList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Five-language localization engine (zh-CN, en, zh-TW, ja, ko) with per-app language preference. */
public final class MonitorI18n {
    public static final String PREFS = "monitor_i18n_v1";
    public static final String KEY_LANG = "language";
    public static final String RAW_TAG = "monitor_raw_content";
    private static volatile String activePreference = "system";
    private static volatile String activeLanguage = "zh-CN";
    private static volatile boolean runtimeInitialized = false;

    private static final Map<String, String[]> EXACT = new HashMap<>(1024);
    private static final String[][] SUBS;
    private static final Map<Character, Character> S2T = new HashMap<>(1024);
    private static final Pattern YI_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*亿");
    private static final Pattern WAN_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*万");
    private static final Map<String, String> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(512, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 2048;
                }
            });

    static {
        EXACT.put("任务", new String[]{"Tasks", "任務", "タスク", "작업"});
        EXACT.put("电脑", new String[]{"Computers", "電腦", "コンピュータ", "컴퓨터"});
        EXACT.put("用量", new String[]{"Usage", "用量", "使用量", "사용량"});
        EXACT.put("我的", new String[]{"Account", "我的", "アカウント", "계정"});
        EXACT.put("工作台", new String[]{"Workbench", "工作台", "ワークベンチ", "워크벤치"});
        EXACT.put("我的电脑", new String[]{"My Computers", "我的電腦", "マイコンピュータ", "내 컴퓨터"});
        EXACT.put("我的账号", new String[]{"My Account", "我的帳號", "マイアカウント", "내 계정"});
        EXACT.put("个人资料", new String[]{"Profile", "個人資料", "プロフィール", "프로필"});
        EXACT.put("编辑资料", new String[]{"Edit Profile", "編輯資料", "プロフィール編集", "프로필 편집"});
        EXACT.put("外观与显示", new String[]{"Appearance & Display", "外觀與顯示", "外観と表示", "화면 및 테마"});
        EXACT.put("提醒与后台", new String[]{"Alerts & Background", "提醒與背景執行", "通知とバックグラウンド", "알림 및 백그라운드"});
        EXACT.put("服务与关于", new String[]{"Service & About", "服務與關於", "サービスと情報", "서비스 및 정보"});
        EXACT.put("界面语言", new String[]{"Language", "介面語言", "表示言語", "언어 설정"});
        EXACT.put("语言", new String[]{"Language", "語言", "言語", "언어"});
        EXACT.put("跟随系统", new String[]{"Follow System", "跟隨系統", "システム設定に従う", "시스템 기본값"});
        EXACT.put("跟随系统语言", new String[]{"System Default", "跟隨系統語言", "システム言語に従う", "시스템 언어 따르기"});
        EXACT.put("取消", new String[]{"Cancel", "取消", "キャンセル", "취소"});
        EXACT.put("确认", new String[]{"Confirm", "確認", "確認", "확인"});
        EXACT.put("确定", new String[]{"OK", "確定", "OK", "확인"});
        EXACT.put("保存", new String[]{"Save", "儲存", "保存", "저장"});
        EXACT.put("完成", new String[]{"Done", "完成", "完了", "완료"});
        EXACT.put("关闭", new String[]{"Close", "關閉", "閉じる", "닫기"});
        EXACT.put("关闭 (Esc)", new String[]{"Close (Esc)", "關閉 (Esc)", "閉じる (Esc)", "닫기 (Esc)"});
        EXACT.put("知道了", new String[]{"Got it", "知道了", "了解", "확인"});
        EXACT.put("返回", new String[]{"Back", "返回", "戻る", "뒤로"});
        EXACT.put("刷新", new String[]{"Refresh", "重新整理", "更新", "새로고침"});
        EXACT.put("重试", new String[]{"Retry", "重試", "再試行", "재시도"});
        EXACT.put("复制", new String[]{"Copy", "複製", "コピー", "복사"});
        EXACT.put("已复制", new String[]{"Copied", "已複製", "コピーしました", "복사됨"});
        EXACT.put("删除", new String[]{"Delete", "刪除", "削除", "삭제"});
        EXACT.put("移除", new String[]{"Remove", "移除", "削除", "제거"});
        EXACT.put("更改", new String[]{"Change", "變更", "変更", "변경"});
        EXACT.put("取消修改", new String[]{"Cancel Edit", "取消修改", "変更をキャンセル", "변경 취소"});
        EXACT.put("仅保存地址", new String[]{"Save URL Only", "僅儲存位址", "URLのみ保存", "주소만 저장"});
        EXACT.put("说明", new String[]{"Info", "說明", "説明", "안내"});
        EXACT.put("查看", new String[]{"View", "檢視", "表示", "보기"});
        EXACT.put("新建", new String[]{"New", "新增", "新規", "새로 만들기"});
        EXACT.put("开启", new String[]{"Enable", "開啟", "有効化", "켜기"});
        EXACT.put("退出", new String[]{"Quit", "結束", "終了", "종료"});
        EXACT.put("打开工作台", new String[]{"Open Workbench", "開啟工作台", "ワークベンチを開く", "워크벤치 열기"});
        EXACT.put("全部", new String[]{"All", "全部", "すべて", "전체"});
        EXACT.put("全部任务", new String[]{"All Tasks", "全部任務", "すべてのタスク", "전체 작업"});
        EXACT.put("进行中", new String[]{"Active", "進行中", "進行中", "진행 중"});
        EXACT.put("已完成", new String[]{"Completed", "已完成", "完了", "완료됨"});
        EXACT.put("待处理", new String[]{"Pending", "待處理", "対応待ち", "대기 중"});
        EXACT.put("待你处理", new String[]{"Action Needed", "待你處理", "確認待ち", "조치 필요"});
        EXACT.put("待命", new String[]{"Idle", "待命", "待機中", "대기"});
        EXACT.put("空闲", new String[]{"Idle", "閒置", "待機中", "유휴"});
        EXACT.put("已归档", new String[]{"Archived", "已封存", "アーカイブ済", "보관됨"});
        EXACT.put("归档", new String[]{"Archive", "封存", "アーカイブ", "보관"});
        EXACT.put("归档任务", new String[]{"Archive Task", "封存任務", "タスクをアーカイブ", "작업 보관"});
        EXACT.put("取消归档", new String[]{"Unarchive", "取消封存", "アーカイブ解除", "보관 해제"});
        EXACT.put("恢复任务", new String[]{"Restore Task", "還原任務", "タスクを復元", "작업 복원"});
        EXACT.put("按项目", new String[]{"By Project", "按專案", "プロジェクト別", "프로젝트별"});
        EXACT.put("列表", new String[]{"List", "清單", "リスト", "목록"});
        EXACT.put("搜索任务", new String[]{"Search tasks", "搜尋任務", "タスクを検索", "작업 검색"});
        EXACT.put("搜索任务、项目或电脑", new String[]{"Search tasks, projects, or computers", "搜尋任務、專案或電腦", "タスク・プロジェクト・PCを検索", "작업, 프로젝트 또는 컴퓨터 검색"});
        EXACT.put("展开搜索", new String[]{"Search", "展開搜尋", "検索を開く", "검색 열기"});
        EXACT.put("这里很清爽", new String[]{"All Clear", "這裡很清爽", "タスクはありません", "모든 작업이 정리되었습니다"});
        EXACT.put("没有找到任务", new String[]{"No matching tasks", "找不到符合的任務", "一致するタスクがありません", "일치하는 작업 없음"});
        EXACT.put("切换任务范围，查看其他工作", new String[]{"Switch filters to view other sessions", "切換任務範圍以檢視其他工作", "フィルターを切り替えて他の履歴を表示", "필터를 전환하여 다른 세션을 확인하세요"});
        EXACT.put("试试其他关键词", new String[]{"Try a different keyword", "試試其他關鍵字", "別のキーワードをお試しください", "다른 검색어를 입력해 보세요"});
        EXACT.put("暂无任务", new String[]{"No tasks yet", "暫無任務", "タスクはまだありません", "작업이 없습니다"});
        EXACT.put("暂无进行中的任务", new String[]{"No active tasks", "暫無進行中的任務", "進行中のタスクはありません", "진행 중인 작업이 없습니다"});
        EXACT.put("暂无归档任务", new String[]{"No archived tasks", "暫無封存任務", "アーカイブされたタスクはありません", "보관된 작업이 없습니다"});
        EXACT.put("当前没有运行中或待处理的活跃任务", new String[]{"No active or pending tasks right now", "目前沒有執行中或待處理的活躍任務", "現在実行中または対応待ちのタスクはありません", "현재 실행 중이거나 대기 중인 작업이 없습니다"});
        EXACT.put("选择一个任务", new String[]{"Select a Task", "選擇一個任務", "タスクを選択", "작업 선택"});
        EXACT.put("查看最终结果、继续回复，或选择电脑与项目目录直接远程发起新任务", new String[]{"Inspect live streams, send follow-ups, or start a remote session on any paired computer.", "檢視即時對話流、繼續回覆，或選擇電腦與專案目錄直接遠端發起新任務。", "リアルタイム出力の確認や返信、または接続済みPCで新しいリモートタスクを開始できます。", "실시간 스트림을 확인하고 후속 지시를 보내거나 연결된 컴퓨터에서 새 원격 작업을 시작하세요."});
        EXACT.put("在左侧点选任意电脑会话查看详情或继续对话，也可直接选择电脑与项目目录远程发起全新任务。", new String[]{"Select any session on the left to inspect its live stream and reply, or start a new remote task on a paired computer.", "在左側點選任意電腦工作階段檢視詳情或繼續對話，也可直接選擇電腦與專案目錄遠端發起全新任務。", "左側からセッションを選択して詳細確認・返信するか、接続済みPCで新しいリモートタスクを開始してください。", "왼쪽에서 세션을 선택해 실시간 대화와 변경사항을 확인하거나 새 원격 작업을 시작하세요."});
        EXACT.put("未归类会话", new String[]{"Uncategorized", "未歸類對話", "未分類セッション", "미분류 세션"});
        EXACT.put("未命名任务", new String[]{"Untitled Task", "未命名任務", "無題のタスク", "제목 없는 작업"});
        EXACT.put("未知电脑", new String[]{"Unknown Computer", "未知電腦", "不明なコンピュータ", "알 수 없는 컴퓨터"});
        EXACT.put("执行中", new String[]{"Running", "執行中", "実行中", "실행 중"});
        EXACT.put("等待批准", new String[]{"Awaiting Approval", "等待批准", "承認待ち", "승인 대기"});
        EXACT.put("等待回答", new String[]{"Awaiting Answer", "等待回答", "回答待ち", "응답 대기"});
        EXACT.put("需要关注", new String[]{"Needs Attention", "需要關注", "要確認", "확인 필요"});
        EXACT.put("执行出错", new String[]{"Error", "執行出錯", "エラー", "오류 발생"});
        EXACT.put("出错", new String[]{"Error", "出錯", "エラー", "오류"});
        EXACT.put("失败", new String[]{"Failed", "失敗", "失敗", "실패"});
        EXACT.put("本轮结束", new String[]{"Turn Completed", "本輪結束", "ターン完了", "턴 완료"});
        EXACT.put("状态未知", new String[]{"Status Unknown", "狀態未知", "状態不明", "상태 알 수 없음"});
        EXACT.put("状态待更新", new String[]{"Updating…", "狀態待更新", "更新待ち", "상태 업데이트 대기"});
        EXACT.put("状态待确认", new String[]{"Verifying…", "狀態待確認", "状態確認中", "상태 확인 중"});
        EXACT.put("部分状态待确认", new String[]{"Partially Verified", "部分狀態待確認", "一部確認中", "일부 상태 확인 중"});
        EXACT.put("暂无法确认", new String[]{"Unverified", "暫無法確認", "確認できません", "확인 불가"});
        EXACT.put("尚未更新", new String[]{"Not Updated", "尚未更新", "未更新", "업데이트 안 됨"});
        EXACT.put("待更新", new String[]{"Pending Update", "待更新", "更新待ち", "업데이트 대기"});
        EXACT.put("在线", new String[]{"Online", "在線", "オンライン", "온라인"});
        EXACT.put("离线", new String[]{"Offline", "離線", "オフライン", "오프라인"});
        EXACT.put("状态待更新/离线", new String[]{"Offline / Updating", "狀態待更新/離線", "オフライン / 更新待ち", "오프라인 / 대기 중"});
        EXACT.put("电脑已离线", new String[]{"Computer Offline", "電腦已離線", "PCがオフラインです", "컴퓨터 오프라인"});
        EXACT.put("正在连接", new String[]{"Connecting…", "正在連線", "接続中…", "연결 중…"});
        EXACT.put("正在重连", new String[]{"Reconnecting…", "正在重新連線", "再接続中…", "재연결 중…"});
        EXACT.put("连接待更新", new String[]{"Syncing…", "連線待更新", "同期中…", "동기화 대기…"});
        EXACT.put("同步中", new String[]{"Syncing", "同步中", "同期中", "동기화 중"});
        EXACT.put("处理中…", new String[]{"Processing…", "處理中…", "処理中…", "처리 중…"});
        EXACT.put("正在读取", new String[]{"Loading…", "正在讀取", "読み込み中…", "불러오는 중…"});
        EXACT.put("正在读取…", new String[]{"Loading…", "正在讀取…", "読み込み中…", "불러오는 중…"});
        EXACT.put("正在启动…", new String[]{"Starting…", "正在啟動…", "起動中…", "시작 중…"});
        EXACT.put("发送中…", new String[]{"Sending…", "傳送中…", "送信中…", "전송 중…"});
        EXACT.put("正在发送…", new String[]{"Sending…", "正在傳送…", "送信中…", "전송 중…"});
        EXACT.put("准备中…", new String[]{"Preparing…", "準備中…", "準備中…", "준비 중…"});
        EXACT.put("刚刚", new String[]{"Just now", "剛剛", "たった今", "방금"});
        EXACT.put("就绪", new String[]{"Ready", "就緒", "準備完了", "준비됨"});
        EXACT.put("工作，尽在眼前", new String[]{"Your AI Agents, Everywhere", "工作，盡在眼前", "すべてのAIエージェントを一目で", "모든 AI 에이전트 작업을 한눈에"});
        EXACT.put("查看每台电脑上的 Claude Code、Codex 与 Antigravity", new String[]{"Monitor and continue Claude Code, Codex, and Antigravity sessions across your computers.", "即時檢視並接續每台電腦上的 Claude Code、Codex 與 Antigravity。", "各PCの Claude Code・Codex・Antigravity の進捗確認と遠隔操作をこれ一つで。", "모든 컴퓨터의 Claude Code, Codex, Antigravity 세션을 실시간으로 확인하고 이어가세요."});
        EXACT.put("登录 Monitor", new String[]{"Sign in to Monitor", "登入 Monitor", "Monitor にサインイン", "Monitor 로그인"});
        EXACT.put("连接 Monitor", new String[]{"Connect Monitor", "連線 Monitor", "Monitor に接続", "Monitor 연결"});
        EXACT.put("登录", new String[]{"Sign In", "登入", "サインイン", "로그인"});
        EXACT.put("建立账号", new String[]{"Create Account", "建立帳號", "アカウント作成", "계정 만들기"});
        EXACT.put("个人同步服务", new String[]{"Self-Hosted Sync Hub", "個人同步服務", "セルフホスト同期サーバー", "셀프 호스팅 동기화 허브"});
        EXACT.put("服务器地址", new String[]{"Server URL", "伺服器位址", "サーバーURL", "서버 주소"});
        EXACT.put("自建服务器 HTTPS 地址", new String[]{"Self-Hosted Server HTTPS URL", "自建伺服器 HTTPS 位址", "セルフホストサーバーのHTTPS URL", "셀프 호스팅 서버 HTTPS 주소"});
        EXACT.put("填写你部署的 Monitor 地址", new String[]{"Enter the HTTPS URL of your self-hosted Monitor server", "填寫你部署的 Monitor 伺服器位址", "デプロイした Monitor サーバーのURLを入力してください", "직접 배포한 Monitor 서버의 HTTPS 주소를 입력하세요"});
        EXACT.put("请先填写有效的 HTTPS 服务器地址", new String[]{"Please enter a valid HTTPS server URL first", "請先填寫有效的 HTTPS 伺服器位址", "有効なHTTPSサーバーURLを入力してください", "유효한 HTTPS 서버 주소를 먼저 입력하세요"});
        EXACT.put("请使用 HTTPS 地址，不含路径、参数或非标准端口", new String[]{"Use an HTTPS root URL without path or query parameters", "請使用 HTTPS 根位址，不含路徑或查詢參數", "パスやクエリを含まないHTTPSルートURLを入力してください", "경로나 쿼리 파라미터가 없는 HTTPS 루트 주소를 사용하세요"});
        EXACT.put("扫码登录", new String[]{"QR Sign-In", "掃碼登入", "QRコードでログイン", "QR 코드 로그인"});
        EXACT.put("浏览器登录", new String[]{"Browser Sign-In", "瀏覽器登入", "ブラウザでログイン", "브라우저 로그인"});
        EXACT.put("改用浏览器确认登录", new String[]{"Sign in via Browser instead", "改用瀏覽器確認登入", "ブラウザでサインイン", "브라우저로 로그인 확인"});
        EXACT.put("改用手机扫码", new String[]{"Use Phone QR Scan instead", "改用手機掃碼", "スマホのQRスキャンに切替", "모바일 QR 스캔 사용"});
        EXACT.put("重新打开浏览器确认", new String[]{"Reopen Browser to Confirm", "重新開啟瀏覽器確認", "ブラウザを再度開いて確認", "브라우저 다시 열어 확인"});
        EXACT.put("复制确认链接", new String[]{"Copy Verification Link", "複製確認連結", "確認リンクをコピー", "인증 링크 복사"});
        EXACT.put("已复制确认链接", new String[]{"Verification Link Copied", "已複製確認連結", "確認リンクをコピーしました", "인증 링크 복사됨"});
        EXACT.put("生成二维码", new String[]{"Generate QR Code", "產生 QR Code", "QRコードを生成", "QR 코드 생성"});
        EXACT.put("刷新二维码", new String[]{"Refresh QR Code", "重新整理 QR Code", "QRコードを更新", "QR 코드 새로고침"});
        EXACT.put("正在生成二维码…", new String[]{"Generating QR code…", "正在產生 QR Code…", "QRコードを生成中…", "QR 코드 생성 중…"});
        EXACT.put("扫一扫", new String[]{"Scan QR", "掃一掃", "QRスキャン", "QR 스캔"});
        EXACT.put("扫描电脑上显示的配对二维码", new String[]{"Scan the pairing QR code displayed on your computer", "掃描電腦上顯示的配對 QR Code", "PCに表示されたペアリングQRコードをスキャン", "컴퓨터 화면에 표시된 페어링 QR 코드를 스캔하세요"});
        EXACT.put("打开闪光灯", new String[]{"Turn on Torch", "開啟閃光燈", "ライトを点灯", "손전등 켜기"});
        EXACT.put("关闭闪光灯", new String[]{"Turn off Torch", "關閉閃光燈", "ライトを消灯", "손전등 끄기"});
        EXACT.put("生成配对码", new String[]{"Generate Pairing Code", "產生配對碼", "ペアリングコードを生成", "페어링 코드 생성"});
        EXACT.put("重新生成", new String[]{"Regenerate", "重新產生", "再生成", "재생성"});
        EXACT.put("10 分钟内有效，仅可使用一次", new String[]{"Valid for 10 minutes · single use", "10 分鐘內有效，僅可使用一次", "10分間有効・1回限り", "10분간 유효 · 1회용"});
        EXACT.put("添加电脑", new String[]{"Add Computer", "新增電腦", "PCを追加", "컴퓨터 추가"});
        EXACT.put("添加其他电脑", new String[]{"Add Another Computer", "新增其他電腦", "他のPCを追加", "다른 컴퓨터 추가"});
        EXACT.put("还没有连接电脑", new String[]{"No Computers Paired Yet", "還沒有連線電腦", "接続されたPCがありません", "연결된 컴퓨터가 없습니다"});
        EXACT.put("确认电脑", new String[]{"Confirm Computer", "確認電腦", "PCを確認", "컴퓨터 확인"});
        EXACT.put("确认登录并连接", new String[]{"Approve & Connect", "確認登入並連線", "承認して接続", "승인 및 연결"});
        EXACT.put("已确认连接", new String[]{"Connection Approved", "已確認連線", "接続を承認しました", "연결 승인됨"});
        EXACT.put("退出登录", new String[]{"Sign Out", "登出", "サインアウト", "로그아웃"});
        EXACT.put("退出这台电脑的登录", new String[]{"Sign Out on This Computer", "登出這台電腦", "このPCからサインアウト", "이 컴퓨터에서 로그아웃"});
        EXACT.put("退出这台 Mac 的登录？", new String[]{"Sign out on this Mac?", "要登出這台 Mac 嗎？", "この Mac からサインアウトしますか？", "이 Mac에서 로그아웃하시겠습니까?"});
        EXACT.put("体验演示模式", new String[]{"Try Demo Mode", "體驗展示模式", "デモモードを試す", "데모 모드 체험"});
        EXACT.put("演示模式", new String[]{"Demo Mode", "展示模式", "デモモード", "데모 모드"});
        EXACT.put("演示模式（离线示例数据）", new String[]{"Demo Mode (Offline Sample Data)", "展示模式（離線範例資料）", "デモモード（オフラインサンプル）", "데모 모드 (오프라인 샘플 데이터)"});
        EXACT.put("当前处于离线演示模式，可自由预览工作台、对话流与 API 折算；连接自建服务器即可同步真实电脑。", new String[]{"Exploring offline Demo Mode with sample tasks, streams, and API cost analytics. Connect your own server anytime.", "目前處於離線展示模式，可自由預覽工作台、對話流與 API 折算；連線自建伺服器即可同步真實電腦。", "オフラインのデモモードを表示中です。タスク詳細やAPIコスト換算をお試しいただけます。", "오프라인 데모 모드입니다. 샘플 작업 스트림과 API 비용 분석을 자유롭게 둘러보세요."});
        EXACT.put("退出演示模式", new String[]{"Exit Demo", "離開展示模式", "デモを終了", "데모 종료"});
        EXACT.put("连接真实服务器", new String[]{"Connect Server", "連線真實伺服器", "サーバーに接続", "실제 서버 연결"});
        EXACT.put("隐私政策", new String[]{"Privacy Policy", "隱私權政策", "プライバシーポリシー", "개인정보처리방침"});
        EXACT.put("查看隐私政策", new String[]{"View Privacy Policy", "檢視隱私權政策", "プライバシーポリシーを見る", "개인정보처리방침 보기"});
        EXACT.put("账号与数据删除", new String[]{"Account & Data Deletion", "帳號與資料刪除", "アカウントとデータの削除", "계정 및 데이터 삭제"});
        EXACT.put("注销并删除账号", new String[]{"Delete Account & Data", "註銷並刪除帳號", "アカウントとデータを完全削除", "계정 및 데이터 영구 삭제"});
        EXACT.put("永久删除此服务器上的账号、所有已配对电脑连接、会话历史与本地凭证。此操作不可撤销。", new String[]{"Permanently delete your account, all paired computers, synced task history, usage records, and local credentials on this server. This cannot be undone.", "永久刪除此伺服器上的帳號、所有已配對電腦連線、工作階段歷史與本機憑證。此操作無法復原。", "このサーバー上のアカウント、接続済みPC、履歴データ、認証情報を完全に削除します。この操作は取り消せません。", "이 서버의 계정, 연결된 모든 컴퓨터, 작업 기록 및 로컬 인증 정보를 영구적으로 삭제합니다. 되돌릴 수 없습니다."});
        EXACT.put("确认永久删除账号", new String[]{"Delete Permanently", "確認永久刪除帳號", "完全に削除する", "영구 삭제 확인"});
        EXACT.put("账号及关联数据已永久删除", new String[]{"Account and associated data permanently deleted", "帳號及關聯資料已永久刪除", "アカウントと関連データを完全に削除しました", "계정 및 관련 데이터가 영구 삭제되었습니다"});
        EXACT.put("相机权限说明", new String[]{"Camera Permission", "相機權限說明", "カメラ権限について", "카메라 권한 안내"});
        EXACT.put("Monitor 仅在您主动使用「扫一扫」配对电脑或扫码登录时使用相机识别二维码，不会采集、存储或上传任何照片与视频。", new String[]{"Monitor uses the camera strictly when you open QR Scanner to pair a computer or sign in. No photos or videos are stored or uploaded.", "Monitor 僅在您主動使用「掃一掃」配對電腦或掃碼登入時使用相機識別 QR Code，不會擷取、儲存或上傳任何照片與影片。", "Monitor はPCペアリングやログイン時のQRコード読み取りにのみカメラを使用し、画像や動画を保存・送信することはありません。", "Monitor는 컴퓨터 페어링 또는 QR 로그인 시 QR 코드를 인식할 때만 카메라를 사용하며 사진이나 영상을 저장·전송하지 않습니다."});
        EXACT.put("继续打开相机", new String[]{"Continue", "繼續開啟相機", "カメラを開く", "계속"});
        EXACT.put("检查更新", new String[]{"Check for Updates", "檢查更新", "アップデートを確認", "업데이트 확인"});
        EXACT.put("前往 Google Play 更新", new String[]{"View on Google Play", "前往 Google Play 更新", "Google Play で確認", "Google Play에서 확인"});
        EXACT.put("任务详情", new String[]{"Task Detail", "任務詳情", "タスク詳細", "작업 상세"});
        EXACT.put("电脑详情", new String[]{"Computer Detail", "電腦詳情", "コンピュータ詳細", "컴퓨터 상세"});
        EXACT.put("对话流", new String[]{"Stream", "對話流", "ストリーム", "대화 스트림"});
        EXACT.put("代码变更", new String[]{"Changes", "程式碼變更", "コード変更", "코드 변경"});
        EXACT.put("文件与验证", new String[]{"Files & Verify", "檔案與驗證", "ファイルと検証", "파일 및 검증"});
        EXACT.put("环境", new String[]{"Env", "環境", "環境", "환경"});
        EXACT.put("环境与会话", new String[]{"Environment & Session", "環境與對話", "環境とセッション", "환경 및 세션"});
        EXACT.put("会话环境与用量", new String[]{"Environment & Usage", "對話環境與用量", "セッション環境と使用量", "세션 환경 및 사용량"});
        EXACT.put("会话详情", new String[]{"Session Details", "對話詳情", "セッション詳細", "세션 상세 정보"});
        EXACT.put("收起对话", new String[]{"Collapse", "收起對話", "折りたたむ", "대화 접기"});
        EXACT.put("展开对话", new String[]{"Expand", "展開對話", "展開する", "대화 펼치기"});
        EXACT.put("↑ 到顶", new String[]{"↑ Top", "↑ 到頂", "↑ 先頭へ", "↑ 맨 위로"});
        EXACT.put("到顶", new String[]{"Top", "到頂", "先頭へ", "맨 위로"});
        EXACT.put("↓ 最新", new String[]{"↓ Latest", "↓ 最新", "↓ 最新へ", "↓ 최신"});
        EXACT.put("最新", new String[]{"Latest", "最新", "最新", "최신"});
        EXACT.put("最新进度", new String[]{"Latest", "最新進度", "最新へ", "최신 진행"});
        EXACT.put("回到底部", new String[]{"Jump to Bottom", "回到底部", "一番下へ", "맨 아래로"});
        EXACT.put("精简流", new String[]{"Compact", "精簡流", "簡潔表示", "요약 스트림"});
        EXACT.put("完整输出", new String[]{"Full Output", "完整輸出", "詳細出力", "전체 출력"});
        EXACT.put("轻量精选", new String[]{"Compact", "輕量精選", "コンパクト", "요약 보기"});
        EXACT.put("完整原始", new String[]{"Full Raw", "完整原始", "フル出力", "전체 원본"});
        EXACT.put("加载完整输出", new String[]{"Load Full Output", "載入完整輸出", "全文を読み込む", "전체 출력 불러오기"});
        EXACT.put("查看完整输出", new String[]{"View Full Output", "檢視完整輸出", "出力をすべて表示", "전체 출력 보기"});
        EXACT.put("正在读取完整输出…", new String[]{"Loading full output…", "正在讀取完整輸出…", "全文を読み込み中…", "전체 출력 불러오는 중…"});
        EXACT.put("正在加载完整内容…", new String[]{"Loading full content…", "正在載入完整內容…", "詳細を読み込み中…", "전체 내용 불러오는 중…"});
        EXACT.put("正在加载完整代码差异…", new String[]{"Loading full diff…", "正在載入完整程式碼差異…", "完全な差分を読み込み中…", "전체 코드 변경사항 불러오는 중…"});
        EXACT.put("较早历史已折叠，当前展示近期实时对话与工具执行轨迹", new String[]{"Earlier history folded · showing recent live conversation and tool execution", "較早歷史已摺疊，目前展示近期即時對話與工具執行軌跡", "過去の履歴を折りたたみ、直近の会話とツール実行を表示しています", "이전 기록은 접혀 있으며 최근 실시간 대화와 도구 실행 내역을 표시합니다"});
        EXACT.put("较早对话已折叠，仅展示近期实时执行流", new String[]{"Earlier turns folded · showing recent live stream", "較早對話已摺疊，僅展示近期即時執行流", "過去の会話を折りたたみ、直近のストリームを表示中", "이전 대화는 접혀 있으며 최근 실시간 스트림만 표시합니다"});
        EXACT.put("正在等待电脑同步实时对话流…", new String[]{"Waiting for computer to sync live stream…", "正在等待電腦同步即時對話流…", "PCからのリアルタイムストリーム同期を待機中…", "컴퓨터의 실시간 대화 스트림 동기화 대기 중…"});
        EXACT.put("思考推理过程", new String[]{"Reasoning", "思考推理過程", "思考プロセス", "추론 과정"});
        EXACT.put("浏览与检索代码", new String[]{"Explored Codebase", "瀏覽與檢索程式碼", "コードの探索・検索", "코드 탐색 및 검색"});
        EXACT.put("修改文件", new String[]{"Edited File", "修改檔案", "ファイル編集", "파일 수정"});
        EXACT.put("终端命令", new String[]{"Terminal Command", "終端機指令", "ターミナルコマンド", "터미널 명령"});
        EXACT.put("执行终端命令", new String[]{"Run Command", "執行終端機指令", "コマンド実行", "터미널 명령 실행"});
        EXACT.put("执行计划", new String[]{"Execution Plan", "執行計畫", "実行プラン", "실행 계획"});
        EXACT.put("工具调用", new String[]{"Tool Call", "工具呼叫", "ツール呼び出し", "도구 호출"});
        EXACT.put("执行提示", new String[]{"Execution Notice", "執行提示", "実行通知", "실행 알림"});
        EXACT.put("最终结果", new String[]{"Final Result", "最終結果", "最終結果", "최종 결과"});
        EXACT.put("保存 TXT", new String[]{"Save TXT", "儲存 TXT", "TXT保存", "TXT 저장"});
        EXACT.put("还没有最终结果", new String[]{"No final result yet", "還沒有最終結果", "最終結果はまだありません", "아직 최종 결과가 없습니다"});
        EXACT.put("最终结果同步未开启", new String[]{"Output sync is disabled", "最終結果同步未開啟", "結果の同期がオフになっています", "최종 결과 동기화가 꺼져 있습니다"});
        EXACT.put("尚未开启账号结果同步", new String[]{"Account output sync is off", "尚未開啟帳號結果同步", "アカウントの結果同期が未有効です", "계정 결과 동기화가 활성화되지 않았습니다"});
        EXACT.put("尚未开启账号结果同步（可在「电脑 -> 同步设置」中开启）", new String[]{"Output sync is off (enable it under Computers -> Sync Settings)", "尚未開啟帳號結果同步（可在「電腦 -> 同步設定」中開啟）", "結果同期がオフです（「コンピュータ → 同期設定」で有効化できます）", "결과 동기화가 꺼져 있습니다 ('컴퓨터 -> 동기화 설정'에서 켤 수 있습니다)"});
        EXACT.put("本轮提交", new String[]{"Last Commit", "本輪提交", "直近のコミット", "최근 커밋"});
        EXACT.put("未提交", new String[]{"Uncommitted", "未提交", "未コミット", "미커밋"});
        EXACT.put("二进制", new String[]{"Binary", "二進位", "バイナリ", "바이너리"});
        EXACT.put("暂无代码变更摘要", new String[]{"No Code Changes Detected", "暫無程式碼變更摘要", "コード変更はありません", "감지된 코드 변경 없음"});
        EXACT.put("查看工作区 Git 状态", new String[]{"Check Git Status", "檢視工作區 Git 狀態", "Gitステータスを確認", "작업 공간 Git 상태 확인"});
        EXACT.put("工作区验证与 Git 检查点", new String[]{"Workspace Verification & Git Checkpoint", "工作區驗證與 Git 檢查點", "ワークスペース検証とGitチェックポイント", "작업 공간 검증 및 Git 체크포인트"});
        EXACT.put("白名单安全跑测与仅本地 Git 检查点（自动跳过敏感凭证文件，绝不自动 push）", new String[]{"Allowlisted test runner & local-only Git checkpoints (skips secret files, never auto-pushes)", "白名單安全跑測與僅本機 Git 檢查點（自動略過敏感憑證檔案，絕不自動 push）", "安全なテスト実行とローカル専用Gitチェックポイント（機密ファイルを除外し自動pushしません）", "안전한 테스트 실행 및 로컬 전용 Git 체크포인트 (민감한 파일 제외, 자동 push 안 함)"});
        EXACT.put("状态", new String[]{"Status", "狀態", "状態", "상태"});
        EXACT.put("▶ 一键跑测", new String[]{"▶ Run Tests", "▶ 一鍵跑測", "▶ テスト実行", "▶ 테스트 실행"});
        EXACT.put("跑测中…", new String[]{"Running…", "跑測中…", "テスト中…", "테스트 중…"});
        EXACT.put("✓ 本地检查点", new String[]{"✓ Local Checkpoint", "✓ 本機檢查點", "✓ ローカルチェックポイント", "✓ 로컬 체크포인트"});
        EXACT.put("↺ 暂存回退", new String[]{"↺ Git Stash", "↺ 暫存回退", "↺ Git Stash", "↺ 스태시(Stash)"});
        EXACT.put("填入会话让代理修复 →", new String[]{"Send failure to agent to fix →", "填入對話讓代理修復 →", "エージェントに修正を依頼 →", "에이전트에게 수정 요청 →"});
        EXACT.put("本地开发预览", new String[]{"Local Dev Preview", "本機開發預覽", "ローカル開発プレビュー", "로컬 개발 프리뷰"});
        EXACT.put("复制真机链接", new String[]{"Copy LAN/Tailscale URL", "複製實機連結", "実機プレビューURLをコピー", "실기기 프리뷰 링크 복사"});
        EXACT.put("复制开放指令", new String[]{"Copy 0.0.0.0 Fix Prompt", "複製開放指令", "0.0.0.0公開プロンプトをコピー", "0.0.0.0 바인딩 요청 복사"});
        EXACT.put("来源电脑", new String[]{"Source Computer", "來源電腦", "実行コンピュータ", "원본 컴퓨터"});
        EXACT.put("查看电脑", new String[]{"View Computer", "檢視電腦", "PCを表示", "컴퓨터 보기"});
        EXACT.put("查看所属电脑", new String[]{"View Computer", "檢視所屬電腦", "PCを表示", "컴퓨터 보기"});
        EXACT.put("项目目录", new String[]{"Project Directory", "專案目錄", "プロジェクトディレクトリ", "프로젝트 디렉터리"});
        EXACT.put("支持远程继续回复与审批", new String[]{"Remote replies & approvals supported", "支援遠端繼續回覆與審批", "リモート返信と承認に対応", "원격 후속 지시 및 승인 지원"});
        EXACT.put("仅可查看状态", new String[]{"Status view only", "僅可檢視狀態", "ステータス表示のみ", "상태 조회 전용"});
        EXACT.put("发送回复", new String[]{"Send", "傳送回覆", "送信", "전송"});
        EXACT.put("发送", new String[]{"Send", "傳送", "送信", "전송"});
        EXACT.put("排入接力", new String[]{"Queue", "排入接力", "キューに追加", "대기열 추가"});
        EXACT.put("撤回", new String[]{"Withdraw", "撤回", "取り消す", "철회"});
        EXACT.put("继续交代下一步任务…", new String[]{"Send follow-up instructions…", "繼續交代下一步任務…", "次の指示を入力…", "다음 지시사항을 입력하세요…"});
        EXACT.put("会话运行中，输入下一步指令排入接力队列…", new String[]{"Session busy · type follow-up to queue for next turn…", "工作階段執行中，輸入下一步指令排入接力佇列…", "実行中・次のターン向けにキューへ追加…", "실행 중 · 다음 턴에 자동 전달할 지시를 입력하세요…"});
        EXACT.put("继续交代下一步指令（Ctrl + Enter 发送，Ctrl + V 粘贴图片）…", new String[]{"Send follow-up instructions (Ctrl+Enter to send, Ctrl+V to paste image)…", "繼續交代下一步指令（Ctrl + Enter 傳送，Ctrl + V 貼上圖片）…", "次の指示を入力（Ctrl+Enterで送信、Ctrl+Vで画像貼付）…", "후속 지시 입력 (Ctrl+Enter 전송, Ctrl+V 이미지 붙여넣기)…"});
        EXACT.put("发消息继续此会话…", new String[]{"Reply to continue this session…", "發訊息繼續此對話…", "返信してセッションを続行…", "메시지를 보내 세션 이어가기…"});
        EXACT.put("图片", new String[]{"Image", "圖片", "画像", "이미지"});
        EXACT.put("附带图片", new String[]{"Attach Image", "附帶圖片", "画像を添付", "이미지 첨부"});
        EXACT.put("转交", new String[]{"Handoff", "轉交", "引き継ぎ", "인계"});
        EXACT.put("⇄ 转交", new String[]{"⇄ Handoff", "⇄ 轉交", "⇄ 引き継ぎ", "⇄ 인계"});
        EXACT.put("跨工具接力转交", new String[]{"Cross-Agent Handoff", "跨工具接力轉交", "別エージェントへ引き継ぎ", "다른 에이전트로 인계"});
        EXACT.put("跨工具接力转交…", new String[]{"Cross-Agent Handoff…", "跨工具接力轉交…", "別エージェントへ引き継ぎ…", "다른 에이전트로 인계…"});
        EXACT.put("新建远程任务", new String[]{"New Remote Task", "新增遠端任務", "新規リモートタスク", "새 원격 작업"});
        EXACT.put("接力启动新会话", new String[]{"Start Handoff Session", "接力啟動新對話", "引き継ぎセッションを開始", "인계 세션 시작"});
        EXACT.put("编程工具与额度调度参谋", new String[]{"Agent & Quota Advisor", "程式工具與額度調度參謀", "ツール＆クォータアドバイザー", "도구 및 한도 어드바이저"});
        EXACT.put("继承电脑模型", new String[]{"Inherit PC Model", "繼承電腦模型", "PCのモデル設定を継承", "PC 모델 설정 유지"});
        EXACT.put("继承电脑设置", new String[]{"Inherit PC Settings", "繼承電腦設定", "PCの設定を継承", "PC 설정 유지"});
        EXACT.put("继承模型", new String[]{"Inherit Model", "繼承模型", "モデル継承", "모델 유지"});
        EXACT.put("模型设置", new String[]{"Model Settings", "模型設定", "モデル設定", "모델 설정"});
        EXACT.put("思考强度", new String[]{"Reasoning Effort", "思考強度", "思考レベル", "추론 강도"});
        EXACT.put("快速模式", new String[]{"Fast Mode", "快速模式", "高速モード", "빠른 모드"});
        EXACT.put("快速", new String[]{"Fast", "快速", "高速", "빠름"});
        EXACT.put("计划模式", new String[]{"Plan Mode", "計畫模式", "プランモード", "계획 모드"});
        EXACT.put("计划", new String[]{"Plan", "計畫", "プラン", "계획"});
        EXACT.put("最低", new String[]{"Minimal", "最低", "最小", "최소"});
        EXACT.put("低", new String[]{"Low", "低", "低", "낮음"});
        EXACT.put("中", new String[]{"Medium", "中", "中", "보통"});
        EXACT.put("高", new String[]{"High", "高", "高", "높음"});
        EXACT.put("极高", new String[]{"Max", "極高", "最高", "최고"});
        EXACT.put("最高", new String[]{"Max", "最高", "最大", "최대"});
        EXACT.put("仅允许这一次", new String[]{"Allow Once", "僅允許這一次", "今回のみ許可", "이번만 허용"});
        EXACT.put("允许一次", new String[]{"Allow Once", "允許一次", "1回許可", "한 번 허용"});
        EXACT.put("✓ 允许一次", new String[]{"✓ Allow Once", "✓ 允許一次", "✓ 1回許可", "✓ 한 번 허용"});
        EXACT.put("拒绝", new String[]{"Deny", "拒絕", "拒否", "거부"});
        EXACT.put("✕ 拒绝", new String[]{"✕ Deny", "✕ 拒絕", "✕ 拒否", "✕ 거부"});
        EXACT.put("发送回答", new String[]{"Submit Answer", "傳送回答", "回答を送信", "답변 제출"});
        EXACT.put("单选", new String[]{"Single choice", "單選", "単一選択", "단일 선택"});
        EXACT.put("可多选", new String[]{"Multiple choice", "可多選", "複数選択可", "복수 선택"});
        EXACT.put("自定义回答（代替选项）", new String[]{"Custom answer (replaces options)", "自訂回答（代替選項）", "自由記述で回答", "직접 입력 (선택지 대체)"});
        EXACT.put("运行中可排入接力队列", new String[]{"Running · replies queue automatically", "執行中可排入接力佇列", "実行中・返信はキューに入ります", "실행 중 · 답장은 대기열에 추가됨"});
        EXACT.put("已排入接力队列，当前轮完成后自动发出", new String[]{"Queued · will send automatically after current turn", "已排入接力佇列，本輪完成後自動發出", "キューに追加しました（現在のターン完了後に自動送信）", "대기열에 추가됨 · 현재 턴 완료 후 자동 전송"});
        EXACT.put("已从接力队列撤回", new String[]{"Removed from relay queue", "已從接力佇列撤回", "キューから取り消しました", "대기열에서 철회됨"});
        EXACT.put("定位报错并修复", new String[]{"Locate & Fix Error", "定位報錯並修復", "エラー原因を特定して修正", "오류 원인 파악 및 수정"});
        EXACT.put("最小复现并跑测试", new String[]{"Minimal Repro & Test", "最小重現並跑測試", "最小再現とテスト実行", "최소 재현 및 테스트"});
        EXACT.put("按此方案执行", new String[]{"Proceed with Plan", "按此方案執行", "このプランで実行", "이 계획대로 진행"});
        EXACT.put("只保留核心改动", new String[]{"Keep Core Changes Only", "只保留核心改動", "コア変更のみ実行", "핵심 변경만 적용"});
        EXACT.put("运行测试验证改动", new String[]{"Run Tests to Verify", "執行測試驗證改動", "テストを実行して検証", "테스트 실행하여 검증"});
        EXACT.put("自查边界与安全", new String[]{"Audit Edge Cases & Security", "自查邊界與安全", "境界条件とセキュリティを確認", "엣지 케이스 및 보안 점검"});
        EXACT.put("总结变更与提交说明", new String[]{"Summarize & Draft Commit", "總結變更與提交說明", "変更要約とコミット文作成", "변경 요약 및 커밋 메시지 작성"});
        EXACT.put("继续推进下一步", new String[]{"Continue Next Step", "繼續推進下一步", "次のステップへ進める", "다음 단계 계속 진행"});
        EXACT.put("运行测试检查状态", new String[]{"Run Test Suite", "執行測試檢查狀態", "テストスイートを実行", "테스트 스위트 실행"});
        EXACT.put("总结进展与待办", new String[]{"Summarize Progress & TODOs", "總結進展與待辦", "進捗と残タスクを要約", "진행 상황 및 할 일 요약"});
        EXACT.put("用量与折算", new String[]{"Usage & API Valuation", "用量與折算", "使用量とAPI換算", "사용량 및 API 환산"});
        EXACT.put("官方额度", new String[]{"Quotas", "官方額度", "公式クォータ", "공식 한도"});
        EXACT.put("官方额度说明", new String[]{"About Official Quotas", "官方額度說明", "公式クォータについて", "공식 한도 안내"});
        EXACT.put("真实窗口读数 · 不同电脑账号独立展示", new String[]{"Direct provider window readings · isolated per account", "真實視窗讀數 · 不同電腦帳號獨立展示", "プロバイダ実測値・PCアカウント別に表示", "실제 제공자 한도 측정값 · 계정별 개별 표시"});
        EXACT.put("Token 统计与 API 折算", new String[]{"Tokens & API Cost", "Token 統計與 API 折算", "トークン統計とAPI換算", "토큰 통계 및 API 비용 환산"});
        EXACT.put("Token 总览与等值 API 价格换算", new String[]{"Token Overview & Equivalent API Cost", "Token 總覽與等值 API 價格換算", "トークン総覧とAPI相当額換算", "토큰 개요 및 API 환산 비용"});
        EXACT.put("Token 消耗与等值 API 折算", new String[]{"Token Usage & Equivalent API Cost", "Token 消耗與等值 API 折算", "トークン消費とAPI相当額", "토큰 사용량 및 API 환산 비용"});
        EXACT.put("按公开标准 API 定价折算本地采集的输入、输出与缓存命中明细（仅供参考）", new String[]{"Estimated from locally observed input, output, and cache hit tokens at public API rates (for reference)", "按公開標準 API 定價折算本機擷取的輸入、輸出與快取命中明細（僅供參考）", "ローカル記録の入力・出力・キャッシュトークンを公開API単価で換算（参考値）", "로컬에서 수집된 입력·출력·캐시 적중 토큰을 공개 API 요금으로 환산한 참고치입니다"});
        EXACT.put("注：按各模型公开官方 API 费率（输入 / 缓存读取 / 缓存写入 / 输出）折算等值成本，用于直观衡量套餐额度含金量。", new String[]{"Note: Equivalent cost estimated using official public API rates (input / cache read / cache write / output) to benchmark subscription value.", "註：按各模型公開官方 API 費率（輸入 / 快取讀取 / 快取寫入 / 輸出）折算等值成本，用於直觀衡量方案額度價值。", "注：各モデルの公開API料金（入力/キャッシュ読取/書込/出力）に基づく相当額であり、サブスクリプション価値の目安です。", "참고: 각 모델의 공식 공개 API 요율(입력/캐시 읽기/캐시 쓰기/출력)로 환산한 동등 비용입니다."});
        EXACT.put("总 Token 消耗", new String[]{"Total Tokens", "總 Token 消耗", "総トークン消費", "총 토큰 사용량"});
        EXACT.put("等值 API 价格", new String[]{"Equivalent API Cost", "等值 API 價格", "API相当額", "동등 API 비용"});
        EXACT.put("缓存命中率", new String[]{"Cache Hit Rate", "快取命中率", "キャッシュヒット率", "캐시 적중률"});
        EXACT.put("缓存节省 API 费", new String[]{"Cache API Savings", "快取節省 API 費", "キャッシュ節約額", "캐시 절감 비용"});
        EXACT.put("项目消耗归因", new String[]{"Project Attribution", "專案消耗歸因", "プロジェクト別消費内訳", "프로젝트별 사용량 귀속"});
        EXACT.put("本地 Token", new String[]{"Local Tokens", "本機 Token", "ローカルトークン", "로컬 토큰"});
        EXACT.put("本地 Token 历史", new String[]{"Local Token History", "本機 Token 歷史", "ローカルトークン履歴", "로컬 토큰 기록"});
        EXACT.put("每日趋势与模型构成", new String[]{"Daily Trends & Model Mix", "每日趨勢與模型構成", "日次推移とモデル内訳", "일별 추이 및 모델 구성"});
        EXACT.put("北京时间周一至周日 · 最近 90 天去重统计与模型构成", new String[]{"Mon–Sun (UTC+8) · 90-day deduplicated totals & model share", "台北/北京時間週一至週日 · 最近 90 天去重統計與模型構成", "月〜日曜（UTC+8）・過去90日間の重複除外統計とモデル比率", "월~일요일(UTC+8) · 최근 90일 중복 제거 통계 및 모델 비중"});
        EXACT.put("模型 Token 占比", new String[]{"Model Token Share", "模型 Token 佔比", "モデル別トークン比率", "모델별 토큰 비중"});
        EXACT.put("其他模型", new String[]{"Other Models", "其他模型", "その他のモデル", "기타 모델"});
        EXACT.put("近 7 天", new String[]{"Last 7d", "近 7 天", "過去7日間", "최근 7일"});
        EXACT.put("今日", new String[]{"Today", "今日", "今日", "오늘"});
        EXACT.put("今日 Token", new String[]{"Today's Tokens", "今日 Token", "今日のトークン", "오늘 토큰"});
        EXACT.put("今日已记录", new String[]{"Recorded Today", "今日已記錄", "本日の記録", "오늘 기록됨"});
        EXACT.put("今日上次记录", new String[]{"Last Recorded Today", "今日上次記錄", "本日の最終記録", "오늘 마지막 기록"});
        EXACT.put("当前视图", new String[]{"Active", "目前檢視", "表示中", "현재 보기"});
        EXACT.put("点击切换", new String[]{"Switch", "點擊切換", "切替", "전환"});
        EXACT.put("每周额度", new String[]{"Weekly Quota", "每週額度", "週間クォータ", "주간 한도"});
        EXACT.put("周额度", new String[]{"Weekly", "週額度", "週間", "주간"});
        EXACT.put("5 小时额度", new String[]{"5-Hour Quota", "5 小時額度", "5時間クォータ", "5시간 한도"});
        EXACT.put("5 小时", new String[]{"5 Hours", "5 小時", "5時間", "5시간"});
        EXACT.put("套餐额度", new String[]{"Plan Quota", "方案額度", "プラン枠", "요금제 한도"});
        EXACT.put("配速均衡", new String[]{"On Pace", "配速均衡", "ペース適正", "페이스 적정"});
        EXACT.put("均速", new String[]{"On Pace", "均速", "適正", "적정"});
        EXACT.put("窗口刚开启", new String[]{"Just Started", "視窗剛開啟", "開始直後", "윈도우 시작됨"});
        EXACT.put("额度已用尽", new String[]{"Quota Exhausted", "額度已用盡", "クォータ上限到達", "한도 소진됨"});
        EXACT.put("额度耗尽", new String[]{"Exhausted", "額度耗盡", "上限到達", "한도 소진"});
        EXACT.put("额度已耗尽", new String[]{"Quota Exhausted", "額度已耗盡", "クォータ枯渇", "한도 소진됨"});
        EXACT.put("受周额度限制", new String[]{"Capped by Weekly Quota", "受週額度限制", "週間クォータ制限中", "주간 한도에 의해 제한됨"});
        EXACT.put("已到重置时间，等待新额度", new String[]{"Reset time reached · awaiting fresh reading", "已到重置時間，等待新額度", "リセット時刻到達・新しい計測値を待機中", "초기화 시간 도달 · 새 측정값 대기 중"});
        EXACT.put("未提供重置时间", new String[]{"Reset time unavailable", "未提供重置時間", "リセット時刻なし", "초기화 시간 정보 없음"});
        EXACT.put("额度信息待更新", new String[]{"Quota pending update", "額度資訊待更新", "クォータ更新待ち", "한도 정보 업데이트 대기"});
        EXACT.put("等待后台读取", new String[]{"Waiting for background read", "等待背景讀取", "バックグラウンド取得待ち", "백그라운드 조회 대기"});
        EXACT.put("最近一次读取成功", new String[]{"Last check succeeded", "最近一次讀取成功", "直近の取得に成功", "최근 조회 성공"});
        EXACT.put("服务方暂未返回新额度", new String[]{"Provider has not returned fresh quota yet", "服務方暫未傳回新額度", "プロバイダから新しい枠が返されていません", "제공자에서 아직 새 한도를 반환하지 않음"});
        EXACT.put("来源电脑的额度读取组件需要更新", new String[]{"Collector on source computer needs an update", "來源電腦的額度讀取元件需要更新", "PC側のコレクター更新が必要です", "원본 컴퓨터의 수집기 업데이트 필요"});
        EXACT.put("暂时无法读取新额度", new String[]{"Unable to read fresh quota right now", "暫時無法讀取新額度", "現在クォータを取得できません", "현재 새 한도를 읽을 수 없습니다"});
        EXACT.put("需要在来源电脑登录 Claude Code", new String[]{"Sign in to Claude Code on the computer", "需要在來源電腦登入 Claude Code", "PC側で Claude Code にログインしてください", "원본 컴퓨터에서 Claude Code 로그인이 필요합니다"});
        EXACT.put("需要在来源电脑登录对应账号", new String[]{"Sign in to the tool on the source computer", "需要在來源電腦登入對應帳號", "PC側で対象ツールにログインしてください", "원본 컴퓨터에서 해당 도구 로그인이 필요합니다"});
        EXACT.put("额度提醒", new String[]{"Quota Alerts", "額度提醒", "クォータ通知", "한도 알림"});
        EXACT.put("提醒", new String[]{"Alerts", "提醒", "通知", "알림"});
        EXACT.put("官方额度提醒", new String[]{"Official Quota Alerts", "官方額度提醒", "公式クォータ通知", "공식 한도 알림"});
        EXACT.put("测试提醒", new String[]{"Send Test Alert", "測試提醒", "テスト通知を送信", "테스트 알림 보내기"});
        EXACT.put("上一周", new String[]{"Previous Week", "上一週", "前の週", "이전 주"});
        EXACT.put("下一周", new String[]{"Next Week", "下一週", "次の週", "다음 주"});
        EXACT.put("返回本周", new String[]{"Jump to This Week", "返回本週", "今週に戻る", "이번 주로 이동"});
        EXACT.put("未提供", new String[]{"N/A", "未提供", "未提供", "미제공"});
        EXACT.put("暂未提供", new String[]{"N/A", "暫未提供", "未提供", "미제공"});
        EXACT.put("对话用量", new String[]{"Session Token Usage", "對話用量", "セッション使用量", "세션 토큰 사용량"});
        EXACT.put("查看明细", new String[]{"Details", "檢視明細", "詳細を見る", "상세 보기"});
        EXACT.put("切换精简小窗", new String[]{"Mini Window", "切換精簡小窗", "ミニ表示", "미니 창"});
        EXACT.put("精简小窗", new String[]{"Compact Window", "精簡小窗", "ミニウィンドウ", "미니 창"});
        EXACT.put("今日额度总览", new String[]{"Today's Quota Overview", "今日額度總覽", "本日のクォータ概要", "오늘의 한도 요약"});
        EXACT.put("双栏全览看板", new String[]{"Dual-Column Bento", "雙欄全覽看板", "2列ダッシュボード", "2단 대시보드"});
        EXACT.put("各工具官方额度", new String[]{"Official Quotas", "各工具官方額度", "各ツールの公式クォータ", "도구별 공식 한도"});
        EXACT.put("今日本地总用量", new String[]{"Today's Local Tokens", "今日本機總用量", "本日のローカルトークン", "오늘 로컬 총 사용량"});
        EXACT.put("活跃任务", new String[]{"Active Tasks", "活躍任務", "アクティブなタスク", "활성 작업"});
        EXACT.put("灵动胶囊", new String[]{"Nano Capsule", "靈動膠囊", "ナノカプセル", "나노 캡슐"});
        EXACT.put("紧凑方卡", new String[]{"Small Tile", "緊湊方卡", "コンパクトカード", "소형 카드"});
        EXACT.put("标准小窗", new String[]{"Standard Stack", "標準小窗", "スタンダード", "표준 미니 창"});
        EXACT.put("双栏看板", new String[]{"Wide Bento", "雙欄看板", "ワイドベントー", "와이드 벤토"});
        EXACT.put("智能总览", new String[]{"Smart Overview", "智慧總覽", "スマート概要", "스마트 요약"});
        EXACT.put("仅活跃任务", new String[]{"Active Tasks Only", "僅活躍任務", "実行中タスクのみ", "활성 작업만"});
        EXACT.put("仅官方额度", new String[]{"Official Quotas Only", "僅官方額度", "公式クォータのみ", "공식 한도만"});
        EXACT.put("浅色", new String[]{"Light", "淺色", "ライト", "라이트"});
        EXACT.put("深色", new String[]{"Dark", "深色", "ダーク", "다크"});
        EXACT.put("云白", new String[]{"Cloud", "雲白", "クラウド", "클라우드"});
        EXACT.put("暖砂", new String[]{"Sand", "暖砂", "サンド", "샌드"});
        EXACT.put("雾青", new String[]{"Mist", "霧青", "ミスト", "미스트"});
        EXACT.put("浅海", new String[]{"Ocean", "淺海", "オーシャン", "오션"});
        EXACT.put("Bing 每日壁纸", new String[]{"Bing Daily Wallpaper", "Bing 每日桌布", "Bing 日替わり壁紙", "Bing 오늘의 배경화면"});
        EXACT.put("自定义壁纸", new String[]{"Custom Wallpaper", "自訂桌布", "カスタム壁紙", "사용자 지정 배경화면"});
        EXACT.put("液态玻璃", new String[]{"Liquid Glass", "液態玻璃", "リキッドガラス", "리퀴드 글래스"});
        EXACT.put("无虚化", new String[]{"No Blur", "無模糊", "ぼかしなし", "블러 없음"});
        EXACT.put("实况通知", new String[]{"Live Tracking Notification", "實況通知", "ライブ追跡通知", "실시간 추적 알림"});
        EXACT.put("开启追踪", new String[]{"Track Live", "開啟追蹤", "ライブ追跡を開始", "실시간 추적 켜기"});
        EXACT.put("开始跟踪", new String[]{"Start Tracking", "開始追蹤", "追跡開始", "추적 시작"});
        EXACT.put("停止跟踪", new String[]{"Stop Tracking", "停止追蹤", "追跡停止", "추적 중지"});
        EXACT.put("追踪中", new String[]{"Tracking", "追蹤中", "追跡中", "추적 중"});
        EXACT.put("后台运行", new String[]{"Background Service", "背景執行", "バックグラウンド実行", "백그라운드 실행"});
        EXACT.put("通知权限", new String[]{"Notification Permission", "通知權限", "通知権限", "알림 권한"});
        EXACT.put("已允许", new String[]{"Granted", "已允許", "許可済み", "허용됨"});
        EXACT.put("未允许", new String[]{"Not Granted", "未允許", "未許可", "허용 안 됨"});
        EXACT.put("锁屏显示任务详情", new String[]{"Show Task Details on Lock Screen", "鎖定畫面顯示任務詳情", "ロック画面にタスク詳細を表示", "잠금 화면에 작업 상세 표시"});
        EXACT.put("已登录设备", new String[]{"Signed-In Devices", "已登入裝置", "ログイン中のデバイス", "로그인된 기기"});
        EXACT.put("登录设备", new String[]{"Signed-In Devices", "登入裝置", "ログインデバイス", "로그인 기기"});
        EXACT.put("当前", new String[]{"Current", "目前裝置", "現在の端末", "현재 기기"});
        EXACT.put("这台电脑", new String[]{"This Computer", "這台電腦", "このコンピュータ", "이 컴퓨터"});
        EXACT.put("这台 Mac", new String[]{"This Mac", "這台 Mac", "この Mac", "이 Mac"});
        EXACT.put("本机连接器尚未安装", new String[]{"Local collector not installed", "本機連接器尚未安裝", "ローカルコレクターが未インストールです", "로컬 수집기가 설치되지 않았습니다"});
        EXACT.put("一键连接这台 Mac", new String[]{"Connect This Mac", "一鍵連線這台 Mac", "この Mac をワンクリック接続", "이 Mac 원클릭 연결"});
        EXACT.put("一键连接这台电脑", new String[]{"Connect This PC", "一鍵連線這台電腦", "この PC をワンクリック接続", "이 PC 원클릭 연결"});
        EXACT.put("暂停同步", new String[]{"Pause Sync", "暫停同步", "同期を一時停止", "동기화 일시정지"});
        EXACT.put("开始同步", new String[]{"Resume Sync", "開始同步", "同期を開始", "동기화 시작"});
        EXACT.put("同步设置", new String[]{"Sync Settings", "同步設定", "同期設定", "동기화 설정"});
        EXACT.put("仅任务状态", new String[]{"Status Only", "僅任務狀態", "ステータスのみ", "작업 상태만"});
        EXACT.put("结果与文件", new String[]{"Results & Files", "結果與檔案", "結果とファイル", "결과 및 파일"});
        EXACT.put("结果、文件与回复", new String[]{"Results, Files & Replies", "結果、檔案與回覆", "結果・ファイル・返信", "결과, 파일 및 답장"});
        EXACT.put("开源与许可", new String[]{"Open Source & Licenses", "開源與授權", "オープンソースとライセンス", "오픈소스 및 라이선스"});
        EXACT.put("查看开源与第三方许可", new String[]{"View Third-Party Notices", "檢視開源與第三方授權", "サードパーティライセンスを見る", "오픈소스 라이선스 보기"});
        EXACT.put("查看第三方开源声明", new String[]{"Third-Party Notices", "檢視第三方開源聲明", "サードパーティライセンス", "서드파티 오픈소스 고지"});
        EXACT.put("查看随附 MiSans 字体许可协议", new String[]{"MiSans Font License", "檢視隨附 MiSans 字型授權條款", "MiSans フォントライセンス", "MiSans 폰트 라이선스 보기"});
        EXACT.put("本应用使用 MiSans 字体，由小米提供，按 MiSans 字体知识产权许可协议授权。Monitor 源码采用 MIT；第三方组件和商标遵循各自条款。", new String[]{"Uses MiSans font licensed by Xiaomi. Monitor source code is MIT-licensed; third-party components and trademarks follow their respective terms.", "本應用使用 MiSans 字型，由小米提供，按 MiSans 字型智慧財產權授權協議授權。Monitor 原始碼採用 MIT；第三方元件與商標遵循各自條款。", "Xiaomi 提供の MiSans フォントを使用しています。Monitor のソースコードは MIT ライセンスで提供されます。", "Xiaomi가 제공하는 MiSans 글꼴을 사용합니다. Monitor 소스코드는 MIT 라이선스를 따릅니다."});
        EXACT.put("本应用使用 MiSans 字体，由小米提供，按 MiSans 字体知识产权许可协议授权。Monitor 自有源码采用 MIT 许可证；二维码编码使用 QRCoder (MIT)；第三方组件与商标遵循各自条款。", new String[]{"Uses MiSans font licensed by Xiaomi. Monitor source code and QRCoder use the MIT License; third-party components and trademarks follow their respective terms.", "本應用使用 MiSans 字型，由小米提供，按 MiSans 字型智慧財產權授權協議授權。Monitor 自有原始碼採用 MIT 授權條款；QR 編碼使用 QRCoder (MIT)；第三方元件與商標遵循各自條款。", "Xiaomi 提供の MiSans フォントを使用。Monitor 本体および QRCoder は MIT ライセンスです。", "Xiaomi의 MiSans 글꼴을 사용하며, Monitor 소스코드와 QRCoder는 MIT 라이선스를 따릅니다."});
        EXACT.put("连接已失效，请重新登录", new String[]{"Session expired · please sign in again", "連線已失效，請重新登入", "セッションの有効期限が切れました。再ログインしてください", "연결이 만료되었습니다. 다시 로그인하세요"});
        EXACT.put("连接已失效，请重新连接工作台", new String[]{"Session expired · please reconnect workbench", "連線已失效，請重新連線工作台", "セッションが切れました。再接続してください", "연결이 만료되었습니다. 워크벤치에 다시 연결하세요"});
        EXACT.put("登录已失效，请重试", new String[]{"Sign-in expired · please try again", "登入已失效，請重試", "ログインの有効期限が切れました。再試行してください", "로그인이 만료되었습니다. 다시 시도하세요"});
        EXACT.put("连接超时，请重试", new String[]{"Connection timed out · please retry", "連線逾時，請重試", "接続がタイムアウトしました。再試行してください", "연결 시간이 초과되었습니다. 다시 시도하세요"});
        EXACT.put("请求超时，请重试", new String[]{"Request timed out · please retry", "請求逾時，請重試", "リクエストがタイムアウトしました。再試行してください", "요청 시간이 초과되었습니다. 다시 시도하세요"});
        EXACT.put("请求较多，请稍后再试", new String[]{"Too many requests · please try again shortly", "請求較多，請稍後再試", "リクエストが集中しています。しばらくしてから再試行してください", "요청이 많습니다. 잠시 후 다시 시도하세요"});
        EXACT.put("访问较频繁，请稍后重试", new String[]{"Rate limit reached · please try again shortly", "存取較頻繁，請稍後重試", "アクセスが集中しています。少し待ってから再試行してください", "요청이 너무 빈번합니다. 잠시 후 다시 시도하세요"});
        EXACT.put("请求较多，稍后自动重试", new String[]{"Busy · retrying automatically…", "請求較多，稍後自動重試", "混雑中・自動的に再試行します", "요청이 많아 잠시 후 자동 재시도합니다"});
        EXACT.put("操作已取消", new String[]{"Cancelled", "操作已取消", "キャンセルしました", "작업이 취소되었습니다"});
        EXACT.put("下载已取消", new String[]{"Download cancelled", "下載已取消", "ダウンロードをキャンセルしました", "다운로드가 취소되었습니다"});
        EXACT.put("图片尺寸过大，请换一张图片", new String[]{"Image is too large · please choose a smaller one", "圖片尺寸過大，請換一張圖片", "画像サイズが大きすぎます。別の画像を選択してください", "이미지 크기가 너무 큽니다. 다른 이미지를 선택하세요"});
        EXACT.put("无法读取这张图片", new String[]{"Unable to read this image", "無法讀取這張圖片", "この画像を読み込めません", "이 이미지를 읽을 수 없습니다"});
        EXACT.put("图片读取失败", new String[]{"Failed to read image", "圖片讀取失敗", "画像の読み込みに失敗しました", "이미지 읽기 실패"});
        EXACT.put("请选择有效的图片文件", new String[]{"Please select a valid image file", "請選擇有效的圖片檔案", "有効な画像ファイルを選択してください", "유효한 이미지 파일을 선택하세요"});
        EXACT.put("请选择相册中的图片", new String[]{"Select an image from gallery", "請選擇相簿中的圖片", "ギャラリーから画像を選択", "갤러리에서 이미지를 선택하세요"});
        EXACT.put("暂时无法打开系统图片选择器", new String[]{"Unable to open system image picker", "暫時無法開啟系統圖片選擇器", "画像ピッカーを開けません", "시스템 이미지 선택기를 열 수 없습니다"});
        EXACT.put("附件", new String[]{"Attachments", "附件", "添付ファイル", "첨부 파일"});
        EXACT.put("移除图片", new String[]{"Remove Image", "移除圖片", "画像を削除", "이미지 제거"});
        EXACT.put("附带截图或图片", new String[]{"Attach Screenshot or Image", "附帶截圖或圖片", "スクリーンショットや画像を添付", "스크린샷 또는 이미지 첨부"});
        EXACT.put("系统通知不可用", new String[]{"System notifications unavailable", "系統通知不可用", "システム通知が利用できません", "시스템 알림을 사용할 수 없습니다"});
        EXACT.put("请在系统设置中打开 Monitor 的通知权限", new String[]{"Please enable notification permission for Monitor in System Settings", "請在系統設定中開啟 Monitor 的通知權限", "システム設定で Monitor の通知権限を許可してください", "시스템 설정에서 Monitor 알림 권한을 허용해 주세요"});
        EXACT.put("通知渠道与开关", new String[]{"Notification Channels & Switches", "通知管道與開關", "通知チャンネルと設定", "알림 채널 및 스위치"});
        EXACT.put("显示内容", new String[]{"Display Content", "顯示內容", "表示内容", "표시 내용"});
        EXACT.put("设计风格", new String[]{"Visual Style", "設計風格", "デザインスタイル", "디자인 스타일"});
        EXACT.put("色彩主题", new String[]{"Color Theme", "色彩主題", "カラーテーマ", "색상 테마"});
        EXACT.put("动态壁纸取色", new String[]{"Dynamic Wallpaper Accent", "動態桌布取色", "壁紙ダイナミックカラー", "배경화면 동적 색상(Material You)"});
        EXACT.put("版本", new String[]{"Version", "版本", "バージョン", "버전"});
        EXACT.put("应用版本", new String[]{"App Version", "應用版本", "アプリバージョン", "앱 버전"});
        EXACT.put("应用更新", new String[]{"App Updates", "應用更新", "アプリの更新", "앱 업데이트"});
        EXACT.put("应用设置", new String[]{"App Settings", "應用設定", "アプリ設定", "앱 설정"});
        EXACT.put("已是最新版本", new String[]{"Up to Date", "已是最新版本", "最新バージョンです", "최신 버전입니다"});
        EXACT.put("最新版", new String[]{"Latest", "最新版", "最新版", "최신 버전"});
        EXACT.put("更换头像", new String[]{"Change Avatar", "更換頭像", "アバターを変更", "프로필 사진 변경"});
        EXACT.put("头像", new String[]{"Avatar", "頭像", "アバター", "프로필 사진"});
        EXACT.put("昵称", new String[]{"Display Name", "暱稱", "表示名", "닉네임"});
        EXACT.put("保存资料", new String[]{"Save Profile", "儲存資料", "プロフィールを保存", "프로필 저장"});
        EXACT.put("头像正在处理，请稍候", new String[]{"Processing avatar…", "頭像正在處理，請稍候", "アバターを処理中…", "프로필 사진 처리 중…"});
        EXACT.put("官方额度：暂无有效窗口", new String[]{"Official Quota: No active window", "官方額度：暫無有效視窗", "公式クォータ：有効な枠なし", "공식 한도: 활성 윈도우 없음"});
        EXACT.put("今日 Token：暂无本地记录", new String[]{"Today's Tokens: No local records yet", "今日 Token：暫無本機記錄", "今日のトークン：ローカル記録なし", "오늘 토큰: 로컬 기록 없음"});
        EXACT.put("额度与今日用量", new String[]{"Quotas & Today's Usage", "額度與今日用量", "クォータと本日の使用量", "한도 및 오늘 사용량"});
        EXACT.put("最低额度", new String[]{"Lowest Quota", "最低額度", "最小残クォータ", "최저 잔여 한도"});
        EXACT.put("额度来源", new String[]{"Quota Source", "額度來源", "クォータ取得元", "한도 출처"});
        EXACT.put("刷新用量", new String[]{"Refresh Usage", "重新整理用量", "使用量を更新", "사용량 새로고침"});
        EXACT.put("暂时无法读取用量", new String[]{"Unable to load usage right now", "暫時無法讀取用量", "現在使用量を読み込めません", "현재 사용량을 불러올 수 없습니다"});
        EXACT.put("等待用量记录", new String[]{"Waiting for usage records", "等待用量記錄", "使用量記録を待機中", "사용량 기록 대기 중"});
        EXACT.put("尚无记录", new String[]{"No records yet", "尚無記錄", "記録なし", "기록 없음"});
        EXACT.put("尚未记录", new String[]{"Not recorded yet", "尚未記錄", "未記録", "아직 기록 없음"});
        EXACT.put("未提供记录", new String[]{"No record available", "未提供記錄", "記録なし", "기록 미제공"});
        EXACT.put("已记录", new String[]{"Recorded", "已記錄", "記録済", "기록됨"});
        EXACT.put("本次对话已记录", new String[]{"Session Usage Recorded", "本次對話已記錄", "このセッションの記録", "이번 세션 기록됨"});
        EXACT.put("连接暂不可用，显示上次记录", new String[]{"Offline · showing last cached snapshot", "連線暫不可用，顯示上次記錄", "オフライン・前回の記録を表示中", "연결 불가 · 마지막 기록 표시 중"});
        EXACT.put("暂未收到官方额度读数 · 打开电脑端 Antigravity 后自动同步", new String[]{"No official quota reading yet · syncs automatically once Antigravity opens on PC", "暫未收到官方額度讀數 · 開啟電腦端 Antigravity 後自動同步", "公式クォータ未取得・PCで Antigravity を開くと自動同期されます", "공식 한도 측정값 없음 · PC에서 Antigravity 실행 시 자동 동기화됩니다"});
        EXACT.put("暂未收到官方额度读数 · 在电脑端登录 Claude Code 或开启状态栏同步后显示", new String[]{"No official quota reading yet · sign in to Claude Code on PC to sync", "暫未收到官方額度讀數 · 在電腦端登入 Claude Code 或開啟狀態列同步後顯示", "公式クォータ未取得・PCで Claude Code にログインすると表示されます", "공식 한도 측정값 없음 · PC에서 Claude Code 로그인 시 표시됩니다"});
        EXACT.put("请求已过期", new String[]{"Request expired", "請求已過期", "リクエストの期限切れ", "요청 만료됨"});
        EXACT.put("请求已取消", new String[]{"Request cancelled", "請求已取消", "リクエストがキャンセルされました", "요청 취소됨"});
        EXACT.put("请求已结束", new String[]{"Request completed", "請求已結束", "リクエスト終了", "요청 종료됨"});
        EXACT.put("已在电脑端处理", new String[]{"Handled on computer", "已在電腦端處理", "PC側で処理済み", "컴퓨터에서 처리됨"});
        EXACT.put("模型选项已变化，请重新选择", new String[]{"Model options changed · please reselect", "模型選項已變化，請重新選擇", "モデル選択肢が更新されました。再選択してください", "모델 옵션이 변경되었습니다. 다시 선택하세요"});
        EXACT.put("刷新提问和批准状态", new String[]{"Refresh Approval & Question Status", "重新整理提問與批准狀態", "承認・質問ステータスを更新", "승인 및 질문 상태 새로고침"});
        EXACT.put("请先登录并连接同步服务", new String[]{"Please sign in and connect to your sync server first", "請先登入並連線同步服務", "先にログインして同期サーバーに接続してください", "먼저 로그인하고 동기화 서버에 연결하세요"});
        EXACT.put("正在向电脑发送新建任务请求…", new String[]{"Sending new task request to computer…", "正在向電腦傳送新增任務請求…", "PCへ新規タスクリクエストを送信中…", "컴퓨터로 새 작업 요청 전송 중…"});
        EXACT.put("启动新任务", new String[]{"Start New Task", "啟動新任務", "新規タスクを開始", "새 작업 시작"});
        EXACT.put("发起新任务", new String[]{"Start New Task", "發起新任務", "新規タスクを開始", "새 작업 시작"});
        EXACT.put("首条任务指令", new String[]{"Initial Prompt", "首條任務指令", "最初の指示", "첫 작업 지시"});
        EXACT.put("立即转交启动", new String[]{"Handoff & Start Now", "立即轉交啟動", "今すぐ引き継いで開始", "지금 인계하여 시작"});
        EXACT.put("目标电脑", new String[]{"Target Computer", "目標電腦", "対象コンピュータ", "대상 컴퓨터"});
        EXACT.put("小米超级岛", new String[]{"Xiaomi HyperIsland", "小米超級島", "Xiaomi HyperIsland", "Xiaomi 하이퍼아일랜드"});
        EXACT.put("流体云", new String[]{"Live Capsule", "流體雲", "ライブカプセル", "라이브 캡슐"});
        EXACT.put("妙享背屏", new String[]{"Rear Display", "妙享背屏", "背面ディスプレイ", "후면 디스플레이"});
        EXACT.put("Pixel 实时更新", new String[]{"Android Live Updates", "Pixel 即時更新", "Android ライブアップデート", "Android 실시간 업데이트"});
        EXACT.put("实况 App", new String[]{"Live Activity Surface", "實況 App", "ライブ表示連携", "실시간 알림 연동"});
        EXACT.put("系统实况设置", new String[]{"System Live Notification Settings", "系統實況設定", "システムのライブ通知設定", "시스템 실시간 알림 설정"});
        EXACT.put("清理时保留实况", new String[]{"Keep Live Tracking When Clearing Notifications", "清理時保留實況", "通知消去時もライブ追跡を維持", "알림 모두 지우기 시 추적 유지"});
        EXACT.put("停止实况通知跟踪", new String[]{"Stop Live Notification Tracking", "停止實況通知追蹤", "ライブ通知の追跡を停止", "실시간 알림 추적 중지"});
        EXACT.put("已支持", new String[]{"Supported", "已支援", "対応済", "지원됨"});
        EXACT.put("待接入", new String[]{"Planned", "待接入", "対応予定", "지원 예정"});
        EXACT.put("待验证", new String[]{"Unverified", "待驗證", "未検証", "검증 대기"});
        EXACT.put("已开启", new String[]{"Enabled", "已開啟", "有効", "켜짐"});
        EXACT.put("默认", new String[]{"Default", "預設", "デフォルト", "기본값"});
        EXACT.put("重新检查", new String[]{"Recheck", "重新檢查", "再確認", "다시 확인"});
        EXACT.put("等待批准，请在电脑上处理", new String[]{"Awaiting approval on computer", "等待批准，請在電腦上處理", "承認待ち・PCまたは詳細画面で確認", "승인 대기 중 · 확인이 필요합니다"});
        EXACT.put("正在确认任务状态", new String[]{"Verifying task status…", "正在確認任務狀態", "タスク状態を確認中…", "작업 상태 확인 중…"});
        EXACT.put("正在读取任务状态", new String[]{"Loading task status…", "正在讀取任務狀態", "タスク状態を読み込み中…", "작업 상태 불러오는 중…"});
        EXACT.put("正在更新任务状态", new String[]{"Updating task status…", "正在更新任務狀態", "タスク状態を更新中…", "작업 상태 업데이트 중…"});
        EXACT.put("更新暂停，正在重连", new String[]{"Paused · reconnecting…", "更新暫停，正在重新連線", "一時停止・再接続中…", "일시 중지 · 재연결 중…"});
        EXACT.put("正在确认", new String[]{"Verifying…", "正在確認", "確認中…", "확인 중…"});
        EXACT.put("任务已归档，已停止跟踪", new String[]{"Task archived · tracking stopped", "任務已封存，已停止追蹤", "アーカイブされたため追跡を停止しました", "작업이 보관되어 추적을 중지했습니다"});
        EXACT.put("电脑已离线，已停止跟踪", new String[]{"Computer offline · tracking stopped", "電腦已離線，已停止追蹤", "PCがオフラインのため追跡を停止しました", "컴퓨터 오프라인으로 추적 중지됨"});
        EXACT.put("执行出错，请打开工作台查看", new String[]{"Task error · open workbench for details", "執行出錯，請開啟工作台檢視", "エラーが発生しました。ワークベンチを確認してください", "오류 발생 · 워크벤치에서 확인하세요"});
        EXACT.put("任务已空闲，已停止跟踪", new String[]{"Task idle · tracking stopped", "任務已閒置，已停止追蹤", "タスク完了・追跡を終了しました", "작업 유휴 상태로 추적 종료됨"});
        EXACT.put("连接中断，已停止跟踪", new String[]{"Disconnected · tracking stopped", "連線中斷，已停止追蹤", "接続切断のため追跡を停止しました", "연결이 끊어져 추적을 중지했습니다"});
        EXACT.put("状态未能确认，已停止跟踪", new String[]{"Status unverified · tracking stopped", "狀態未能確認，已停止追蹤", "状態未確認のため追跡を停止しました", "상태 확인 불가로 추적 중지됨"});
        EXACT.put("状态未确认，跟踪已停止", new String[]{"Status unverified · tracking stopped", "狀態未確認，追蹤已停止", "状態未確認・追跡停止", "상태 미확인 · 추적 중지됨"});
        EXACT.put("系统已结束本次跟踪", new String[]{"System ended live tracking session", "系統已結束本次追蹤", "システムにより追跡が終了しました", "시스템에서 이번 추적을 종료했습니다"});
        EXACT.put("系统已结束跟踪", new String[]{"Tracking ended by system", "系統已結束追蹤", "追跡が終了しました", "시스템이 추적을 종료함"});
        EXACT.put("跟踪已结束", new String[]{"Tracking Ended", "追蹤已結束", "追跡終了", "추적 종료됨"});
        EXACT.put("直至任务结束", new String[]{"Until task completes", "直至任務結束", "タスク完了まで", "작업 완료 시까지"});
        EXACT.put("扫码连接电脑", new String[]{"Scan QR to Pair Computer", "掃碼連線電腦", "QRスキャンでPCを接続", "QR 스캔으로 컴퓨터 연결"});
        EXACT.put("将电脑上的配对二维码放入框内", new String[]{"Align the computer's pairing QR code inside the frame", "將電腦上的配對 QR Code 放入框內", "PCのペアリングQRコードを枠内に合わせてください", "컴퓨터의 페어링 QR 코드를 사각형 안에 맞추세요"});
        EXACT.put("开启相机", new String[]{"Enable Camera", "開啟相機", "カメラを有効化", "카메라 켜기"});
        EXACT.put("重试相机", new String[]{"Retry Camera", "重試相機", "カメラを再試行", "카메라 다시 시도"});
        EXACT.put("一键回到顶部", new String[]{"Scroll to Top", "一鍵回到頂部", "一番上へ戻る", "맨 위로 이동"});
        EXACT.put("结果同步", new String[]{"Output Sync", "結果同步", "結果の同期", "결과 동기화"});
        EXACT.put("同步会话流与任务输出", new String[]{"Sync Live Stream & Task Outputs", "同步對話流與任務輸出", "ストリームと出力を同期", "대화 스트림 및 작업 출력 동기화"});
        EXACT.put("输出同步已关闭", new String[]{"Output sync disabled", "輸出同步已關閉", "出力同期オフ", "출력 동기화 꺼짐"});
        EXACT.put("同步链路诊断", new String[]{"Sync Latency Diagnostics", "同步鏈路診斷", "同期レイテンシ診断", "동기화 경로 진단"});
        EXACT.put("正在测速同步…", new String[]{"Measuring sync latency…", "正在測速同步…", "同期速度を計測中…", "동기화 속도 측정 중…"});
        EXACT.put("我已确认，检查连接", new String[]{"I've Approved · Check Connection", "我已確認，檢查連線", "承認済み・接続を確認", "승인 완료 · 연결 확인"});
        EXACT.put("重新发起登录", new String[]{"Restart Sign-In", "重新發起登入", "ログインをやり直す", "로그인 다시 시작"});
        EXACT.put("重试登录", new String[]{"Retry Sign-In", "重試登入", "ログインを再試行", "로그인 재시도"});
        EXACT.put("继续确认", new String[]{"Continue Verification", "繼續確認", "確認を続ける", "확인 계속"});
        EXACT.put("确认桌面端登录", new String[]{"Approve Desktop Sign-In", "確認桌面端登入", "デスクトップのログインを承認", "데스크톱 로그인 승인"});
        EXACT.put("确认登录桌面端", new String[]{"Approve Desktop Sign-In", "確認登入桌面端", "デスクトップログインを承認", "데스크톱 로그인 승인"});
        EXACT.put("已确认，电脑端将自动完成登录或连接", new String[]{"Approved · your computer will sign in automatically", "已確認，電腦端將自動完成登入或連線", "承認しました。PC側で自動的に接続されます", "승인되었습니다. 컴퓨터에서 자동으로 연결됩니다"});
        EXACT.put("配对已过期，请在电脑端重新发起", new String[]{"Pairing code expired · please regenerate on your computer", "配對已過期，請在電腦端重新發起", "ペアリング期限切れです。PC側で再生成してください", "페어링이 만료되었습니다. 컴퓨터에서 다시 생성하세요"});
        EXACT.put("返回添加电脑", new String[]{"Back to Add Computer", "返回新增電腦", "PC追加に戻る", "컴퓨터 추가로 돌아가기"});
        EXACT.put("连接这台电脑", new String[]{"Connect This Computer", "連線這台電腦", "このPCを接続", "이 컴퓨터 연결"});
        EXACT.put("移除电脑", new String[]{"Remove Computer", "移除電腦", "PCを削除", "컴퓨터 제거"});
        EXACT.put("移除这台电脑？", new String[]{"Remove this computer?", "要移除這台電腦嗎？", "このPCを削除しますか？", "이 컴퓨터를 제거하시겠습니까?"});
        EXACT.put("未找到这条任务", new String[]{"Task not found", "找不到這條任務", "タスクが見つかりません", "작업을 찾을 수 없습니다"});
        EXACT.put("未找到这台电脑", new String[]{"Computer not found", "找不到這台電腦", "PCが見つかりません", "컴퓨터를 찾을 수 없습니다"});
        EXACT.put("退出 Monitor？", new String[]{"Sign out of Monitor?", "要登出 Monitor 嗎？", "Monitor からサインアウトしますか？", "Monitor에서 로그아웃하시겠습니까?"});
        EXACT.put("这台手机会断开账号连接，并结束当前实况\n电脑上的任务不受影响", new String[]{"This phone will disconnect from your account and stop active live notifications.\nTasks running on your computers will not be affected.", "這台手機會中斷帳號連線，並結束目前實況通知。\n電腦上的任務不受影響。", "この端末のアカウント接続を解除し、ライブ追跡を停止します。\nPC上で実行中のタスクには影響しません。", "이 휴대폰의 계정 연결이 해제되고 실시간 알림이 종료됩니다.\n컴퓨터에서 실행 중인 작업에는 영향을 주지 않습니다."});
        EXACT.put("当前手机", new String[]{"This Phone", "目前手機", "このスマートフォン", "현재 휴대폰"});
        EXACT.put("未命名设备", new String[]{"Unnamed Device", "未命名裝置", "名称未設定デバイス", "이름 없는 기기"});
        EXACT.put("未登录", new String[]{"Not Signed In", "未登入", "未ログイン", "로그인되지 않음"});
        EXACT.put("已收起", new String[]{"Collapsed", "已收起", "折りたたみ済", "접힘"});
        EXACT.put("已展开", new String[]{"Expanded", "已展開", "展開済", "펼쳐짐"});
        EXACT.put("收起", new String[]{"Collapse", "收起", "折りたたむ", "접기"});
        EXACT.put("收起输出", new String[]{"Collapse Output", "收起輸出", "出力を折りたたむ", "출력 접기"});
        EXACT.put("展开全文", new String[]{"Expand Full Text", "展開全文", "全文を表示", "전체 펼치기"});
        EXACT.put("收起全文", new String[]{"Collapse Full Text", "收起全文", "全文を折りたたむ", "전체 접기"});
        EXACT.put("展开剩余全文", new String[]{"Show Remaining", "展開剩餘全文", "残りをすべて表示", "나머지 전체 보기"});
        EXACT.put("恢复末尾精简摘要", new String[]{"Back to Tail Summary", "恢復末尾精簡摘要", "末尾の要約表示に戻す", "요약 보기로 돌아가기"});
        EXACT.put("刷新最终结果", new String[]{"Refresh Final Result", "重新整理最終結果", "最終結果を更新", "최종 결과 새로고침"});
        EXACT.put("查看全部", new String[]{"View All", "檢視全部", "すべて表示", "모두 보기"});
        EXACT.put("变更", new String[]{"Changes", "變更", "変更", "변경"});
        EXACT.put("安全暂存回退 (git stash)", new String[]{"Safe Git Stash", "安全暫存回退 (git stash)", "安全な Git Stash", "안전한 Git Stash"});
        EXACT.put("请定位上述报错或失败的根本原因，直接修复并运行验证确认恢复正常。", new String[]{"Please locate the root cause of the error above, fix it directly, and run verification tests.", "請定位上述報錯或失敗的根本原因，直接修復並執行驗證確認恢復正常。", "上記のエラーの根本原因を特定して修正し、検証テストを実行して正常動作を確認してください。", "위 오류의 근본 원인을 찾아 수정하고 검증 테스트를 실행해 정상 작동을 확인해 주세요."});
        EXACT.put("请先用最小范围复现该问题，修复后运行相关测试汇报结果。", new String[]{"Please reproduce the issue minimally first, apply the fix, and report the test results.", "請先用最小範圍重現該問題，修復後執行相關測試回報結果。", "最小範囲で問題を再現した上で修正し、関連テストの結果を報告してください。", "최소 범위로 문제를 재현한 뒤 수정하고 관련 테스트 결과를 보고해 주세요."});
        EXACT.put("方案确认无误，请按此方案逐步实施修改并运行测试验证。", new String[]{"Plan approved. Please implement it step by step and run tests to verify.", "方案確認無誤，請按此方案逐步實施修改並執行測試驗證。", "プランを承認します。順を追って実装し、テストで検証してください。", "계획을 승인합니다. 단계별로 구현하고 테스트를 실행해 검증해 주세요."});
        EXACT.put("请精简上述方案，只做最核心、改动最小的部分并执行。", new String[]{"Please simplify the plan above to the minimal core changes only and proceed.", "請精簡上述方案，只做最核心、改動最小的部分並執行。", "上記プランを最小限のコア変更のみに絞って実行してください。", "위 계획을 가장 핵심적이고 최소한의 변경만 남기도록 간소화하여 진행해 주세요."});
        EXACT.put("请针对刚才修改的代码运行相关测试与构建检查，确认没有引入回归。", new String[]{"Please run relevant tests and build checks on the recent changes to ensure zero regressions.", "請針對剛才修改的程式碼執行相關測試與建置檢查，確認沒有引入回歸問題。", "直近の変更に対して関連テストとビルドを実行し、リグレッションがないことを確認してください。", "방금 수정한 코드에 대해 관련 테스트와 빌드 검사를 실행하여 회귀 오류가 없는지 확인해 주세요."});
        EXACT.put("请审视本轮代码变更，检查是否有遗漏的边界情况、异常处理或权限安全问题。", new String[]{"Please review the current changes for missed edge cases, error handling, or security issues.", "請審視本輪程式碼變更，檢查是否有遺漏的邊界情況、例外處理或權限安全問題。", "今回の変更に境界条件の漏れ、例外処理、権限・セキュリティ上の問題がないか点検してください。", "이번 코드 변경사항에서 누락된 엣지 케이스, 예외 처리 또는 보안 문제가 없는지 점검해 주세요."});
        EXACT.put("请简要总结本轮修改的文件与核心逻辑，并草拟一段清晰的 Git 提交说明。", new String[]{"Please briefly summarize the modified files and core logic, and draft a clean Git commit message.", "請簡要總結本輪修改的檔案與核心邏輯，並草擬一段清晰的 Git 提交說明。", "変更したファイルと主要ロジックを簡潔にまとめ、Gitコミットメッセージ案を作成してください。", "수정된 파일과 핵심 로직을 간략히 요약하고 깔끔한 Git 커밋 메시지를 작성해 주세요."});
        EXACT.put("请继续推进下一步，完成后汇报验证结果。", new String[]{"Please proceed to the next step and report verification results when done.", "請繼續推進下一步，完成後回報驗證結果。", "次のステップへ進み、完了後に検証結果を報告してください。", "다음 단계를 계속 진행하고 완료 후 검증 결과를 보고해 주세요."});
        EXACT.put("请运行当前项目的测试套件，汇报通过情况与待处理项。", new String[]{"Please run the project's test suite and report pass/fail status and remaining items.", "請執行目前專案的測試套件，回報通過情況與待處理事項。", "プロジェクトのテストスイートを実行し、結果と残課題を報告してください。", "현재 프로젝트의 테스트 스위트를 실행하고 통과 여부와 남은 항목을 보고해 주세요."});
        EXACT.put("请简要总结目前已完成的内容，以及接下来还需要处理的事项。", new String[]{"Please summarize what has been completed so far and what remains to be done.", "請簡要總結目前已完成的內容，以及接下來還需要處理的事項。", "これまでの完了事項と残りの作業を簡潔にまとめてください。", "지금까지 완료된 내용과 앞으로 처리해야 할 사항을 간략히 요약해 주세요."});
        EXACT.put("外观与个性化背景", new String[]{"Appearance & Wallpaper", "外觀與個人化背景", "外観と壁紙", "외관 및 배경화면"});
        EXACT.put("深浅模式", new String[]{"Color Mode", "深淺模式", "カラーモード", "테마 모드"});
        EXACT.put("浅色主题", new String[]{"Light", "淺色主題", "ライト", "라이트"});
        EXACT.put("深色主题", new String[]{"Dark", "深色主題", "ダーク", "다크"});
        EXACT.put("背景风格与壁纸（仅应用内生效，不影响系统桌面）", new String[]{"In-app background & wallpaper (does not affect your system desktop)", "背景風格與桌布（僅應用內生效，不影響系統桌面）", "アプリ内背景と壁紙（システムのデスクトップには影響しません）", "앱 내부 배경 및 배경화면 (시스템 바탕화면에 영향 없음)"});
        EXACT.put("必应日图", new String[]{"Bing Daily", "Bing 日圖", "Bing 日替わり", "Bing 오늘의 사진"});
        EXACT.put("本地图片", new String[]{"Local Image", "本機圖片", "ローカル画像", "로컬 이미지"});
        EXACT.put("自定义图片", new String[]{"Custom Image", "自訂圖片", "カスタム画像", "사용자 이미지"});
        EXACT.put("更换本地图片…", new String[]{"Change Local Image…", "更換本機圖片…", "ローカル画像を変更…", "로컬 이미지 변경…"});
        EXACT.put("刷新今日壁纸", new String[]{"Refresh Today's Wallpaper", "重新整理今日桌布", "今日の壁紙を更新", "오늘의 배경화면 새로고침"});
        EXACT.put("正在获取…", new String[]{"Fetching…", "正在取得…", "取得中…", "가져오는 중…"});
        EXACT.put("查看 Bing 图片详情", new String[]{"View on Bing", "檢視 Bing 圖片詳情", "Bing で詳細を見る", "Bing에서 상세 보기"});
        EXACT.put("快速预设（点选预设或下方无极微调）", new String[]{"Quick Presets (or fine-tune smoothly below)", "快速預設（點選預設或下方無段微調）", "クイックプリセット（または下のスライダーで微調整）", "빠른 프리셋 (또는 아래 슬라이더로 미세 조정)"});
        EXACT.put("轻雾隐约", new String[]{"Frosted", "輕霧隱約", "フロスト", "프로스트"});
        EXACT.put("均衡沉浸", new String[]{"Balanced", "均衡沉浸", "バランス", "밸런스"});
        EXACT.put("晶莹通透", new String[]{"Clear", "晶瑩通透", "クリア", "클리어"});
        EXACT.put("原画直显", new String[]{"Vivid", "原畫直顯", "ビビッド", "비비드"});
        EXACT.put("壁纸透明度（透出比例无极调节）", new String[]{"Wallpaper Opacity", "桌布透明度", "壁紙の不透明度", "배경화면 투명도"});
        EXACT.put("背景柔焦磨砂度（无极调节）", new String[]{"Background Blur", "背景柔焦模糊度", "背景のぼかし度", "배경 블러 강도"});
        EXACT.put("关闭窗口时最小化到系统托盘", new String[]{"Minimize to System Tray on Close", "關閉視窗時最小化到系統匣", "閉じるボタンでシステムトレイに格納", "창을 닫을 때 시스템 트레이로 최소화"});
        EXACT.put("在后台静默保持连接与官方额度低余量提醒，双击托盘图标随时唤起", new String[]{"Stay connected in background for low-quota alerts; double-click tray icon to reopen", "在背景保持連線與官方額度低餘量提醒，雙擊系統匣圖示隨時喚起", "バックグラウンドで接続とクォータ通知を維持。トレイアイコンのダブルクリックで再表示", "백그라운드에서 연결 및 한도 알림을 유지하며 트레이 아이콘 더블클릭으로 열 수 있습니다"});
        EXACT.put("官方额度提醒设置", new String[]{"Quota Alert Settings", "官方額度提醒設定", "クォータ通知設定", "한도 알림 설정"});
        EXACT.put("账号结果同步：已开启", new String[]{"Output Sync: Enabled", "帳號結果同步：已開啟", "結果同期：有効", "결과 동기화: 켜짐"});
        EXACT.put("开启账号结果同步", new String[]{"Enable Output Sync", "開啟帳號結果同步", "結果同期を有効化", "결과 동기화 켜기"});
        EXACT.put("同步最终结果？", new String[]{"Enable Output Sync?", "同步最終結果？", "最終結果の同期を有効にしますか？", "최종 결과 동기화를 켜시겠습니까?"});
        EXACT.put("开启后，可在所有已登录设备查看最终结果和下载配套文件。", new String[]{"When enabled, you can view live streams, final outputs, and download files across signed-in devices.", "開啟後，可在所有已登入裝置檢視最終結果並下載附屬檔案。", "有効にすると、ログイン済みの全デバイスで最終結果の閲覧やファイルのダウンロードが可能になります。", "활성화하면 로그인된 모든 기기에서 최종 결과를 확인하고 파일을 다운로드할 수 있습니다."});
        EXACT.put("精简小窗尺寸与显示内容", new String[]{"Compact Mini-Window & Layout", "精簡小窗尺寸與顯示內容", "ミニウィンドウのサイズと表示", "미니 창 크기 및 표시 항목"});
        EXACT.put("小窗预览", new String[]{"Preview Mini", "小窗預覽", "ミニ表示", "미니 창 미리보기"});
        EXACT.put("立即切换小窗预览", new String[]{"Switch to Mini Window", "立即切換小窗預覽", "ミニウィンドウに切替", "미니 창으로 전환"});
        EXACT.put("小窗尺寸预设（支持手动拖拽窗口边缘，布局随宽高自动重排）", new String[]{"Size Presets (freely resizable; layout adapts automatically)", "小窗尺寸預設（支援手動拖曳視窗邊緣，版面自動重排）", "サイズプリセット（ウィンドウ端のドラッグで自由にリサイズ可能）", "크기 프리셋 (창 모서리를 드래그해 자유롭게 크기 조절 가능)"});
        EXACT.put("灵动胶囊 (368×240)", new String[]{"Nano Capsule (368×240)", "靈動膠囊 (368×240)", "ナノカプセル (368×240)", "나노 캡슐 (368×240)"});
        EXACT.put("紧凑方卡 (384×356)", new String[]{"Small Tile (384×356)", "緊湊方卡 (384×356)", "コンパクト (384×356)", "소형 카드 (384×356)"});
        EXACT.put("标准小窗 (420×484)", new String[]{"Standard (420×484)", "標準小窗 (420×484)", "スタンダード (420×484)", "표준 미니 창 (420×484)"});
        EXACT.put("双栏看板 (648×436)", new String[]{"Wide Bento (648×436)", "雙欄看板 (648×436)", "ワイドベントー (648×436)", "와이드 벤토 (648×436)"});
        EXACT.put("小窗默认显示模式", new String[]{"Default Mini-Window Mode", "小窗預設顯示模式", "ミニウィンドウのデフォルト表示", "미니 창 기본 표시 모드"});
        EXACT.put("智能总览（额度 + 任务）", new String[]{"Smart Overview (Quotas + Tasks)", "智慧總覽（額度 + 任務）", "スマート概要（枠＋タスク）", "스마트 요약 (한도 + 작업)"});
        EXACT.put("仅显示活跃任务", new String[]{"Active Tasks Only", "僅顯示活躍任務", "実行中タスクのみ", "활성 작업만 표시"});
        EXACT.put("仅显示官方额度", new String[]{"Official Quotas Only", "僅顯示官方額度", "公式クォータのみ", "공식 한도만 표시"});
        EXACT.put("小窗显示模块", new String[]{"Visible Mini-Window Modules", "小窗顯示模組", "表示モジュール", "표시 모듈"});
        EXACT.put("最低官方额度与重置倒计时", new String[]{"Lowest Official Quota & Reset Timer", "最低官方額度與重置倒數", "最小残クォータとリセット残り時間", "최저 공식 한도 및 초기화 타이머"});
        EXACT.put("在小窗顶部优先展示剩余比例最低的官方额度进度条", new String[]{"Highlight the lowest remaining official quota bar at the top of the mini window", "在小窗頂部優先展示剩餘比例最低的官方額度進度條", "残り割合が最も少ない公式クォータをミニウィンドウ上部に優先表示", "미니 창 상단에 잔여 비율이 가장 낮은 공식 한도 바를 우선 표시합니다"});
        EXACT.put("Codex / Claude / AGY 多工具微缩速览条", new String[]{"Codex / Claude / AGY Multi-Tool Strip", "Codex / Claude / AGY 多工具速覽列", "マルチツールミニステータスバー", "다중 도구 요약 스트립"});
        EXACT.put("横向并排展示各工具实时剩余比例或当日用量", new String[]{"Side-by-side live remaining quota % or today's tokens per tool", "橫向並排展示各工具即時剩餘比例或當日用量", "各ツールの残枠または当日トークンを横並び表示", "각 도구의 실시간 잔여 한도 또는 오늘 사용량을 나란히 표시합니다"});
        EXACT.put("今日本地已记录 Token 总量", new String[]{"Today's Recorded Local Tokens", "今日本機已記錄 Token 總量", "本日の記録済みローカルトークン合計", "오늘 기록된 로컬 토큰 합계"});
        EXACT.put("汇总各在线电脑今日采集到的本地 Token", new String[]{"Aggregate today's local tokens observed across paired computers", "彙整各在線電腦今日擷取到的本機 Token", "接続済みPCで本日記録されたローカルトークンを集計", "연결된 컴퓨터에서 오늘 수집된 로컬 토큰을 합산합니다"});
        EXACT.put("任务行显示来源电脑、目录与会话 Token", new String[]{"Show Computer, Folder & Session Tokens on Task Rows", "任務列顯示來源電腦、目錄與對話 Token", "タスク行にPC名・フォルダ・トークンを表示", "작업 행에 컴퓨터, 폴더 및 세션 토큰 표시"});
        EXACT.put("在标准与双栏小窗中显示完整上下文与实时摘要", new String[]{"Display full project context and live summaries in Standard and Wide Bento sizes", "在標準與雙欄小窗中顯示完整脈絡與即時摘要", "標準およびワイド表示でプロジェクト情報と要約を表示", "표준 및 와이드 미니 창에서 전체 컨텍스트와 실시간 요약을 표시합니다"});
        EXACT.put("同步诊断", new String[]{"Sync Diagnostics", "同步診斷", "同期診断", "동기화 진단"});
        EXACT.put("立即测速同步", new String[]{"Test Sync Latency", "立即測速同步", "同期速度を計測", "동기화 속도 측정"});
        EXACT.put("测速中…", new String[]{"Testing…", "測速中…", "計測中…", "측정 중…"});
        EXACT.put("本机显示", new String[]{"Displayed Here", "本機顯示", "この端末で表示", "현재 기기 표시"});
        EXACT.put("服务 → 本机", new String[]{"Hub → Client", "服務 → 本機", "サーバー → 端末", "서버 → 기기"});
        EXACT.put("登录设备管理", new String[]{"Signed-In Devices & Sessions", "登入裝置管理", "ログインデバイス管理", "로그인 기기 및 세션 관리"});
        EXACT.put("刷新设备列表", new String[]{"Refresh Devices", "重新整理裝置清單", "デバイス一覧を更新", "기기 목록 새로고침"});
        EXACT.put("当前桌面端", new String[]{"This Desktop", "目前桌面端", "現在のデスクトップ", "현재 데스크톱"});
        EXACT.put("退出此设备", new String[]{"Revoke Device", "登出此裝置", "この端末を解除", "이 기기 로그아웃"});
        EXACT.put("退出会话", new String[]{"Revoke Session", "登出工作階段", "セッションを解除", "세션 로그아웃"});
        EXACT.put("浏览器 · 授权了当前桌面端连接", new String[]{"Browser · Authorized this desktop connection", "瀏覽器 · 授權了目前桌面端連線", "ブラウザ・このデスクトップ接続を承認", "브라우저 · 현재 데스크톱 연결을 승인함"});
        EXACT.put("退出当前电脑登录？", new String[]{"Sign out on this computer?", "要登出目前電腦嗎？", "このPCからサインアウトしますか？", "이 컴퓨터에서 로그아웃하시겠습니까?"});
        EXACT.put("这台 Windows 电脑上的桌面端会断开账号连接，电脑上正在运行的任务不受影响。", new String[]{"This Windows desktop client will disconnect from your account. Running tasks on your computers will not be affected.", "這台 Windows 電腦上的桌面端會中斷帳號連線，電腦上正在執行的任務不受影響。", "この Windows デスクトップアプリの接続を解除します。PC上で実行中のタスクには影響しません。", "이 Windows 데스크톱 앱의 계정 연결이 해제됩니다. 실행 중인 작업에는 영향을 주지 않습니다."});
        EXACT.put("最小化", new String[]{"Minimize", "最小化", "最小化", "최소화"});
        EXACT.put("最大化", new String[]{"Maximize", "最大化", "最大化", "최대화"});
        EXACT.put("向下还原", new String[]{"Restore", "向下還原", "元に戻す", "이전 크기로 복원"});
        EXACT.put("可在手机继续", new String[]{"Continuable", "可遠端繼續", "リモート続行可", "원격 이어하기 가능"});
        EXACT.put("电脑正在使用", new String[]{"In Use on PC", "電腦正在使用", "PCで使用中", "PC에서 사용 중"});
        EXACT.put("仅可查看", new String[]{"View Only", "僅可檢視", "閲覧のみ", "조회 전용"});
        EXACT.put("打开手机 Monitor 点右上角「扫一扫」，一键登录并连接这台电脑", new String[]{"Open Monitor on your phone and tap Scan QR to sign in and pair this computer", "開啟手機 Monitor 點右上角「掃一掃」，一鍵登入並連線這台電腦", "スマホの Monitor で右上「QRスキャン」をタップし、ログインとPC接続を完了してください", "모바일 Monitor에서 우측 상단 'QR 스캔'을 눌러 로그인 및 컴퓨터 연결을 완료하세요"});
        EXACT.put("打开手机 Monitor 点右上角「扫一扫」，一键登录并连接这台 Mac", new String[]{"Open Monitor on your phone and tap Scan QR to sign in and pair this Mac", "開啟手機 Monitor 點右上角「掃一掃」，一鍵登入並連線這台 Mac", "スマホの Monitor で右上「QRスキャン」をタップし、ログインとこの Mac の接続を完了してください", "모바일 Monitor에서 우측 상단 'QR 스캔'을 눌러 로그인 및 이 Mac 연결을 완료하세요"});
        EXACT.put("打开手机 Monitor 点右上角「扫一扫」，确认登录桌面端", new String[]{"Open Monitor on your phone and tap Scan QR to approve desktop sign-in", "開啟手機 Monitor 點右上角「掃一掃」，確認登入桌面端", "スマホの Monitor で右上「QRスキャン」をタップし、デスクトップのログインを承認してください", "모바일 Monitor에서 우측 상단 'QR 스캔'을 눌러 데스크톱 로그인을 승인하세요"});
        EXACT.put("请在打开的浏览器页面确认本次连接，确认后自动进入工作台", new String[]{"Approve this connection in your browser; the workbench will open automatically", "請在開啟的瀏覽器頁面確認本次連線，確認後自動進入工作台", "開いたブラウザ画面で接続を承認すると、自動的にワークベンチが開きます", "열린 브라우저 페이지에서 연결을 승인하면 자동으로 워크벤치가 열립니다"});
        EXACT.put("改用手机扫码一键登录", new String[]{"Use Phone QR Scan instead", "改用手機掃碼一鍵登入", "スマホのQRスキャンに切替", "모바일 QR 스캔으로 로그인"});
        EXACT.put("正在生成登录二维码…", new String[]{"Generating sign-in QR code…", "正在產生登入 QR Code…", "ログインQRコードを生成中…", "로그인 QR 코드 생성 중…"});
        EXACT.put("主要导航", new String[]{"Main Navigation", "主要導覽", "メインナビゲーション", "주요 탐색"});
        EXACT.put("关联 Google 账号", new String[]{"Link Google Account", "連結 Google 帳號", "Google アカウントを連携", "Google 계정 연결"});
        EXACT.put("此 Google 账号将可以登录你的 Monitor 工作台。请先验证 Monitor 账号密码。", new String[]{"This Google account will be able to sign in to your Monitor workbench. Verify your Monitor password first.", "此 Google 帳號將可登入你的 Monitor 工作台。請先驗證 Monitor 帳號密碼。", "この Google アカウントで Monitor にログインできるようになります。パスワードを確認してください。", "이 Google 계정으로 Monitor 워크벤치에 로그인할 수 있게 됩니다. 먼저 비밀번호를 확인하세요."});
        EXACT.put("Monitor 密码", new String[]{"Monitor Password", "Monitor 密碼", "Monitor パスワード", "Monitor 비밀번호"});
        EXACT.put("验证并继续", new String[]{"Verify & Continue", "驗證並繼續", "確認して続行", "확인 및 계속"});
        EXACT.put("状态已过期", new String[]{"Status Stale", "狀態已過期", "ステータス期限切れ", "상태 만료됨"});
        EXACT.put("跟踪中", new String[]{"Tracking", "追蹤中", "追跡中", "추적 중"});
        EXACT.put("连接实况", new String[]{"Connect Live App", "連線實況", "ライブ通知を接続", "실시간 앱 연결"});
        EXACT.put("连接工作台", new String[]{"Connect Workbench", "連線工作台", "ワークベンチに接続", "워크벤치 연결"});
        EXACT.put("使用 Google 登录", new String[]{"Sign in with Google", "使用 Google 登入", "Google でサインイン", "Google 계정으로 로그인"});
        EXACT.put("邮箱 / 账号", new String[]{"Email / Username", "信箱 / 帳號", "メール / ユーザー名", "이메일 / 계정"});
        EXACT.put("密码 · 至少 12 位", new String[]{"Password · at least 12 characters", "密碼 · 至少 12 位", "パスワード（12文字以上）", "비밀번호 · 12자 이상"});
        EXACT.put("密码", new String[]{"Password", "密碼", "パスワード", "비밀번호"});
        EXACT.put("设备名称", new String[]{"Device Name", "裝置名稱", "デバイス名", "기기 이름"});
        EXACT.put("我的手机", new String[]{"My Phone", "我的手機", "マイスマートフォン", "내 휴대폰"});
        EXACT.put("我的浏览器", new String[]{"My Browser", "我的瀏覽器", "マイブラウザ", "내 브라우저"});
        EXACT.put("查看全部任务", new String[]{"View All Tasks", "檢視全部任務", "すべてのタスクを表示", "전체 작업 보기"});
        EXACT.put("其他任务", new String[]{"Other Tasks", "其他任務", "その他のタスク", "기타 작업"});
        EXACT.put("最近输出", new String[]{"Recent Output", "最近輸出", "直近の出力", "최근 출력"});
        EXACT.put("暂无输出。", new String[]{"No output yet.", "暫無輸出。", "出力はまだありません。", "아직 출력이 없습니다."});
        EXACT.put("输出同步已关闭。", new String[]{"Output sync is disabled.", "輸出同步已關閉。", "出力同期はオフです。", "출력 동기화가 꺼져 있습니다."});
        EXACT.put("设置输出同步", new String[]{"Configure Output Sync", "設定輸出同步", "出力同期を設定", "출력 동기화 설정"});
        EXACT.put("时间", new String[]{"Updated", "時間", "更新日時", "시간"});
        EXACT.put("项目", new String[]{"Project", "專案", "プロジェクト", "프로젝트"});
        EXACT.put("实况", new String[]{"Live", "實況", "ライブ", "실시간"});
        EXACT.put("移除头像", new String[]{"Remove Avatar", "移除頭像", "アバターを削除", "프로필 사진 제거"});
        EXACT.put("正在保存", new String[]{"Saving…", "正在儲存…", "保存中…", "저장 중…"});
        EXACT.put("未连接", new String[]{"Disconnected", "未連線", "未接続", "연결 안 됨"});
        EXACT.put("已连接", new String[]{"Connected", "已連線", "接続済み", "연결됨"});
        EXACT.put("同步最近输出", new String[]{"Sync Recent Output", "同步最近輸出", "直近の出力を同期", "최근 출력 동기화"});
        EXACT.put("保存到个人服务，供手机查看；可能包含代码和项目内容。关闭后清除已同步输出。", new String[]{"Store task outputs on your self-hosted hub for mobile viewing; turning off clears synced outputs.", "儲存到個人服務供手機檢視；可能包含程式碼與專案內容。關閉後會清除已同步輸出。", "スマホから確認できるよう出力を同期サーバーに保存します。オフにすると保存済み出力を消去します。", "모바일에서 볼 수 있도록 개인 서버에 출력을 저장합니다. 끄면 동기화된 출력이 삭제됩니다."});
        EXACT.put("默认筛选", new String[]{"Default Filter", "預設篩選", "デフォルトフィルター", "기본 필터"});
        EXACT.put("完整 App", new String[]{"Full App", "完整 App", "フルアプリ", "전체 앱"});
        EXACT.put("退出这台 App", new String[]{"Revoke This App", "登出這台 App", "このアプリを解除", "이 앱 연결 해제"});
        EXACT.put("断开实况设备", new String[]{"Disconnect Live Device", "中斷實況裝置", "ライブ端末を解除", "실시간 기기 연결 해제"});
        EXACT.put("当前设备", new String[]{"Current Device", "目前裝置", "現在のデバイス", "현재 기기"});
        EXACT.put("使用配对码", new String[]{"Use Pairing Code", "使用配對碼", "ペアリングコードを使用", "페어링 코드 사용"});
        EXACT.put("在电脑端连接程序中填写服务地址。", new String[]{"Enter the Server URL in the computer connector.", "在電腦端連線程式中填寫服務位址。", "PC側のコネクターにサーバーURLを入力します。", "컴퓨터 커넥터에 서버 주소를 입력하세요."});
        EXACT.put("输入配对码，完成连接。", new String[]{"Enter the pairing code to finish connecting.", "輸入配對碼，完成連線。", "ペアリングコードを入力して接続を完了します。", "페어링 코드를 입력해 연결을 완료하세요."});
        EXACT.put("服务地址", new String[]{"Server URL", "服務位址", "サーバーURL", "서버 주소"});
        EXACT.put("复制配对码", new String[]{"Copy Pairing Code", "複製配對碼", "ペアリングコードをコピー", "페어링 코드 복사"});
        EXACT.put("已复制配对码", new String[]{"Pairing Code Copied", "已複製配對碼", "コピーしました", "페어링 코드 복사됨"});
        EXACT.put("配对码已过期，重新生成", new String[]{"Code Expired · Regenerate", "配對碼已過期，重新產生", "期限切れ・再生成", "코드 만료됨 · 재생성"});
        EXACT.put("10 分钟有效 · 仅限一次", new String[]{"Valid for 10 minutes · single use", "10 分鐘有效 · 僅限一次", "10分間有効・1回限り", "10분간 유효 · 1회용"});
        EXACT.put("打开相机", new String[]{"Open Camera", "開啟相機", "カメラを開く", "카메라 열기"});
        EXACT.put("取消打开", new String[]{"Cancel", "取消開啟", "キャンセル", "취소"});
        EXACT.put("关闭相机", new String[]{"Close Camera", "關閉相機", "カメラを閉じる", "카메라 닫기"});
        EXACT.put("从相册识别", new String[]{"Scan from Image", "從相簿辨識", "画像から読み取る", "이미지에서 스캔"});
        EXACT.put("输入配对链接", new String[]{"Enter Pairing Link", "輸入配對連結", "ペアリングURLを入力", "페어링 링크 입력"});
        EXACT.put("电脑显示的链接", new String[]{"Link displayed on computer", "電腦顯示的連結", "PCに表示されたリンク", "컴퓨터에 표시된 링크"});
        EXACT.put("继续", new String[]{"Continue", "繼續", "続行", "계속"});
        EXACT.put("确认登录并连接电脑", new String[]{"Approve & Pair Computer", "確認登入並連線電腦", "ログインとPC接続を承認", "로그인 및 컴퓨터 연결 승인"});
        EXACT.put("一键登录并连接", new String[]{"Sign In & Pair Collector", "一鍵登入並連線", "ログイン＆コレクター接続", "원클릭 로그인 및 연결"});
        EXACT.put("登录桌面端工作台", new String[]{"Desktop Workbench Sign-In", "登入桌面端工作台", "デスクトップワークベンチにログイン", "데스크톱 워크벤치 로그인"});
        EXACT.put("取消配对", new String[]{"Cancel Pairing", "取消配對", "ペアリングをキャンセル", "페어링 취소"});
        EXACT.put("已取消配对", new String[]{"Pairing Cancelled", "已取消配對", "ペアリングをキャンセルしました", "페어링 취소됨"});
        EXACT.put("二维码已过期", new String[]{"QR Code Expired", "QR Code 已過期", "QRコードの期限切れ", "QR 코드 만료됨"});
        EXACT.put("连接这台设备", new String[]{"Approve This Device", "連線這台裝置", "このデバイスを接続", "이 기기 연결 승인"});
        EXACT.put("取消连接", new String[]{"Decline", "取消連線", "接続をキャンセル", "연결 취소"});
        EXACT.put("已取消连接", new String[]{"Connection Declined", "已取消連線", "接続をキャンセルしました", "연결 취소됨"});
        EXACT.put("连接链接已过期", new String[]{"Link Expired", "連線連結已過期", "リンクの有効期限切れ", "연결 링크 만료됨"});
        EXACT.put("退出当前登录？", new String[]{"Sign out of current session?", "要登出目前登入嗎？", "現在のセッションからサインアウトしますか？", "현재 세션에서 로그아웃하시겠습니까?"});
        EXACT.put("下次打开时需重新登录。已连接电脑上的任务会继续运行。", new String[]{"You will need to sign in again next time. Running tasks on paired computers will continue unaffected.", "下次開啟時需重新登入。已連線電腦上的任務會繼續執行。", "次回開く際に再ログインが必要です。接続済みPC上のタスクはそのまま実行されます。", "다음에 열 때 다시 로그인해야 합니다. 연결된 컴퓨터의 작업은 계속 실행됩니다."});
        EXACT.put("验证与检查点", new String[]{"Verify & Checkpoints", "驗證與檢查點", "検証とチェックポイント", "검증 및 체크포인트"});
        EXACT.put("一键跑测", new String[]{"Run Tests", "一鍵跑測", "テスト実行", "테스트 실행"});
        EXACT.put("本地检查点", new String[]{"Local Checkpoint", "本機檢查點", "ローカルチェックポイント", "로컬 체크포인트"});
        EXACT.put("暂存回退", new String[]{"Git Stash", "暫存回退", "Git Stash", "Git Stash"});
        EXACT.put("保持连接", new String[]{"Stay Connected", "保持連線", "接続について", "연결 안내"});
        EXACT.put("关于连接", new String[]{"About Connection", "關於連線", "接続について", "연결 정보"});
        EXACT.put("名字", new String[]{"Display Name", "名稱", "表示名", "이름"});
        EXACT.put("总览", new String[]{"Overview", "總覽", "概要", "요약"});
        EXACT.put("横向双栏速览", new String[]{"Dual-Column Ribbon", "橫向雙欄速覽", "2列ステータス", "2단 요약"});
        EXACT.put("近 7 日总 Token 趋势", new String[]{"7-Day Token Trend", "近 7 日總 Token 趨勢", "過去7日間のトークン推移", "최근 7일 토큰 추이"});
        EXACT.put("今日主力模型占比", new String[]{"Today's Top Models", "今日主力模型佔比", "本日の主要モデル比率", "오늘 주요 모델 비중"});
        EXACT.put("最近主力模型占比", new String[]{"Recent Top Models", "最近主力模型佔比", "直近の主要モデル比率", "최근 주요 모델 비중"});
        EXACT.put("今日已记录本地用量", new String[]{"Today's Recorded Local Usage", "今日已記錄本機用量", "本日の記録済みローカル使用量", "오늘 기록된 로컬 사용량"});
        EXACT.put("当前没有活跃任务\n所有电脑会话待命中", new String[]{"No active tasks\nAll computer sessions are idle", "目前沒有活躍任務\n所有電腦工作階段待命中", "実行中のタスクはありません\nすべてのPCセッションは待機中です", "활성 작업 없음\n모든 컴퓨터 세션이 대기 중입니다"});
        EXACT.put("当前没有进行中的任务\n电脑会话均已完成或待命", new String[]{"No active tasks\nAll computer sessions are completed or idle", "目前沒有進行中的任務\n電腦工作階段均已完成或待命", "進行中のタスクはありません\nPCセッションは完了または待機中です", "진행 중인 작업 없음\n컴퓨터 세션이 완료되었거나 대기 중입니다"});
        EXACT.put("没有匹配的任务\n试试其他关键词，或调整来源与状态筛选", new String[]{"No matching tasks\nTry another keyword or adjust tool/status filters", "找不到符合的任務\n試試其他關鍵字，或調整來源與狀態篩選", "一致するタスクがありません\n別のキーワードやフィルターをお試しください", "일치하는 작업이 없습니다\n다른 검색어나 필터를 시도해 보세요"});
        EXACT.put("这里很清爽\n切换「全部任务」可查看历史记录", new String[]{"All Clear\nSwitch to All to view past sessions", "這裡很清爽\n切換「全部」可檢視歷史記錄", "タスクはありません\n「すべて」に切り替えると履歴を表示できます", "모든 작업이 정리되었습니다\n'전체'로 전환하여 이전 기록을 확인하세요"});
        EXACT.put("高频复用上下文显著摊薄成本", new String[]{"High context reuse significantly reduces API cost", "高頻重用脈絡顯著攤薄成本", "コンテキスト再利用によりコストを大幅削減", "높은 컨텍스트 재사용으로 비용 대폭 절감"});
        EXACT.put("等待同步额度", new String[]{"Waiting for quota sync", "等待同步額度", "クォータ同期を待機中", "한도 동기화 대기 중"});
        EXACT.put("周窗口", new String[]{"Weekly", "週視窗", "週間枠", "주간"});
        EXACT.put("5h 窗口", new String[]{"5h Window", "5h 視窗", "5時間枠", "5시간"});
        EXACT.put("实时读数", new String[]{"Live Reading", "即時讀數", "実測値", "실시간 측정"});
        EXACT.put("刷新中…", new String[]{"Refreshing…", "重新整理中…", "更新中…", "새로고침 중…"});
        EXACT.put("重试原消息", new String[]{"Retry Message", "重試原訊息", "メッセージを再送", "원래 메시지 재시도"});
        EXACT.put("展开对话 ▾", new String[]{"Expand ▾", "展開對話 ▾", "展開 ▾", "대화 펼치기 ▾"});
        EXACT.put("翻页 →", new String[]{"More →", "翻頁 →", "次へ →", "더보기 →"});
        EXACT.put("更多 ↓", new String[]{"More ↓", "更多 ↓", "もっと見る ↓", "더보기 ↓"});
        EXACT.put("暂无在线", new String[]{"None online", "暫無在線", "オンラインなし", "온라인 없음"});
        EXACT.put("待同步", new String[]{"Syncing", "待同步", "同期待ち", "동기화 대기"});
        EXACT.put("等待同步", new String[]{"Waiting for sync", "等待同步", "同期待ち", "동기화 대기"});
        EXACT.put("Ctrl + F 搜索任务", new String[]{"Ctrl + F Search", "Ctrl + F 搜尋任務", "Ctrl + F タスク検索", "Ctrl + F 작업 검색"});
        EXACT.put("F5 立即刷新", new String[]{"F5 Refresh", "F5 立即重新整理", "F5 更新", "F5 새로고침"});
        EXACT.put("所属电脑", new String[]{"Computer", "所屬電腦", "コンピュータ", "소속 컴퓨터"});
        EXACT.put("接续状态", new String[]{"Continuation", "接續狀態", "続行ステータス", "이어하기 상태"});
        EXACT.put("推理与规划过程", new String[]{"Reasoning & planning", "推理與規劃過程", "推論とプランニング", "추론 및 계획 과정"});
        EXACT.put("正在读取完整思考内容…", new String[]{"Loading full reasoning…", "正在讀取完整思考內容…", "思考プロセスの全文を読み込み中…", "전체 추론 내용 불러오는 중…"});
        EXACT.put("浏览与检索文件", new String[]{"Explored files", "瀏覽與檢索檔案", "ファイルの探索・検索", "파일 탐색 및 검색"});
        EXACT.put("文件变更", new String[]{"File edit", "檔案變更", "ファイル変更", "파일 변경"});
        EXACT.put("错误报告摘要", new String[]{"Error Summary", "錯誤報告摘要", "エラー概要", "오류 요약"});
        EXACT.put("Token 统计", new String[]{"Tokens", "Token 統計", "トークン", "토큰"});
        EXACT.put("每日趋势", new String[]{"Trends", "每日趨勢", "日次推移", "일별 추이"});
        EXACT.put("实时窗口", new String[]{"Live windows", "即時視窗", "リアルタイム", "실시간 윈도우"});
        EXACT.put("API 折算", new String[]{"API value", "API 折算", "API換算", "API 환산"});
        EXACT.put("模型构成", new String[]{"Model mix", "模型構成", "モデル内訳", "모델 구성"});
        EXACT.put("90 天趋势", new String[]{"90-day trend", "90 天趨勢", "90日間の推移", "90일 추이"});
        EXACT.put("按周查看每日 Token 与模型构成", new String[]{"Weekly view of daily tokens & model mix", "按週檢視每日 Token 與模型構成", "週ごとの日次トークンとモデル内訳", "주별 일일 토큰 및 모델 구성"});
        EXACT.put("查看 Token 统计", new String[]{"View Tokens", "檢視 Token 統計", "トークン統計を見る", "토큰 통계 보기"});
        EXACT.put("帮助与反馈", new String[]{"Help & Feedback", "幫助與回饋", "ヘルプとフィードバック", "도움말 및 피드백"});
        EXACT.put("新手引导", new String[]{"Getting Started", "新手引導", "はじめに", "시작 가이드"});
        EXACT.put("反馈与建议", new String[]{"Feedback", "回饋與建議", "フィードバック", "피드백"});
        EXACT.put("报告问题", new String[]{"Report a Problem", "回報問題", "問題を報告", "문제 신고"});
        EXACT.put("功能建议", new String[]{"Suggest a Feature", "功能建議", "機能をリクエスト", "기능 제안"});
        EXACT.put("邮件反馈", new String[]{"Email Us", "郵件回饋", "メールで連絡", "이메일 문의"});
        EXACT.put("复制诊断信息", new String[]{"Copy Diagnostics", "複製診斷資訊", "診断情報をコピー", "진단 정보 복사"});
        EXACT.put("下载电脑端", new String[]{"Get Desktop App", "下載電腦端", "デスクトップ版を入手", "데스크톱 앱 받기"});
        EXACT.put("下载手机 App", new String[]{"Get Android App", "下載手機 App", "Android アプリを入手", "Android 앱 받기"});
        EXACT.put("遇到问题或有新想法？提交时会自动附带应用版本、系统版本与设备型号，不包含服务器地址、账号或任务内容。", new String[]{"Found a problem or have an idea? Reports include the app version, OS version and device model — never your server address, account or task content.", "遇到問題或有新想法？提交時會自動附帶應用版本、系統版本與裝置型號，不包含伺服器位址、帳號或任務內容。", "問題やアイデアがありますか？送信時にアプリ・OS バージョンと端末モデルを自動添付します。サーバーアドレス、アカウント、タスク内容は含まれません。", "문제나 아이디어가 있나요? 앱 버전, OS 버전, 기기 모델이 자동 첨부되며 서버 주소, 계정, 작업 내용은 포함되지 않습니다."});
        EXACT.put("遇到问题或有新想法？提交时会自动附带应用版本与系统信息，不包含服务器地址、账号或任务内容。", new String[]{"Found a problem or have an idea? Reports include the app version and system info — never your server address, account or task content.", "遇到問題或有新想法？提交時會自動附帶應用版本與系統資訊，不包含伺服器位址、帳號或任務內容。", "問題やアイデアがありますか？送信時にアプリのバージョンとシステム情報を自動添付します。サーバーアドレス、アカウント、タスク内容は含まれません。", "문제나 아이디어가 있나요? 앱 버전과 시스템 정보가 자동 첨부되며 서버 주소, 계정, 작업 내용은 포함되지 않습니다."});
        EXACT.put("请先安装或启用邮件应用", new String[]{"Please install or enable an email app", "請先安裝或啟用郵件應用", "メールアプリをインストールまたは有効にしてください", "이메일 앱을 설치하거나 활성화하세요"});
        EXACT.put("分享到电脑", new String[]{"Send to Computer", "分享到電腦", "PCに送る", "컴퓨터로 보내기"});
        EXACT.put("在电脑上下载 Monitor 桌面端：", new String[]{"Download the Monitor desktop app on your computer:", "在電腦上下載 Monitor 桌面端：", "PCで Monitor デスクトップ版をダウンロード：", "컴퓨터에서 Monitor 데스크톱 앱 다운로드:"});
        EXACT.put("跳过", new String[]{"Skip", "略過", "スキップ", "건너뛰기"});
        EXACT.put("跳过引导", new String[]{"Skip guide", "略過引導", "ガイドをスキップ", "가이드 건너뛰기"});
        EXACT.put("开始了解", new String[]{"Take a Tour", "開始了解", "ツアーを開始", "둘러보기"});
        EXACT.put("下一步", new String[]{"Next", "下一步", "次へ", "다음"});
        EXACT.put("上一步", new String[]{"Back", "上一步", "戻る", "이전"});
        EXACT.put("开始使用", new String[]{"Get Started", "開始使用", "はじめる", "시작하기"});
        EXACT.put("设置服务器地址", new String[]{"Set Server Address", "設定伺服器位址", "サーバーアドレスを設定", "서버 주소 설정"});
        EXACT.put("查看部署指南", new String[]{"View Deployment Guide", "檢視部署指南", "デプロイガイドを見る", "배포 가이드 보기"});
        EXACT.put("打开下载页", new String[]{"Open Download Page", "開啟下載頁", "ダウンロードページを開く", "다운로드 페이지 열기"});
        EXACT.put("欢迎使用 Monitor", new String[]{"Welcome to Monitor", "歡迎使用 Monitor", "Monitor へようこそ", "Monitor에 오신 것을 환영합니다"});
        EXACT.put("一部手机，随时掌握每台电脑上 Codex、Claude Code 与 Antigravity 的 AI 编程任务。", new String[]{"Keep track of Codex, Claude Code and Antigravity coding tasks on every computer — right from your phone.", "一支手機，隨時掌握每台電腦上 Codex、Claude Code 與 Antigravity 的 AI 程式設計任務。", "スマホひとつで、すべての PC の Codex・Claude Code・Antigravity のタスクを把握できます。", "휴대폰 하나로 모든 컴퓨터의 Codex, Claude Code, Antigravity 코딩 작업을 확인하세요."});
        EXACT.put("在桌面上统一查看所有电脑的 AI 编程任务，离开座位后也能用手机继续跟进。", new String[]{"See AI coding tasks from all your computers in one place, and keep following up on your phone when you step away.", "在桌面上統一檢視所有電腦的 AI 程式設計任務，離開座位後也能用手機繼續跟進。", "すべての PC の AI コーディングタスクをデスクトップで一元管理し、席を離れてもスマホで続きを追えます。", "모든 컴퓨터의 AI 코딩 작업을 한곳에서 보고, 자리를 비워도 휴대폰으로 계속 확인하세요."});
        EXACT.put("离开电脑，也不错过进度", new String[]{"Away from your desk, never out of the loop", "離開電腦，也不錯過進度", "席を離れても進捗を見逃さない", "자리를 비워도 진행 상황을 놓치지 마세요"});
        EXACT.put("实时查看对话流与代码变更，远程回复、回答提问、单次批准操作；实况通知会提醒等待处理的任务。", new String[]{"Watch live streams and code changes, reply remotely, answer questions and approve single actions. Live notifications flag tasks that need you.", "即時檢視對話流與程式碼變更，遠端回覆、回答提問、單次批准操作；實況通知會提醒等待處理的任務。", "ストリームやコード変更をリアルタイムで確認し、リモート返信・質問への回答・単発の承認ができます。対応が必要なタスクはライブ通知でお知らせします。", "실시간 스트림과 코드 변경을 보고, 원격으로 답장·질문 응답·단일 승인을 할 수 있습니다. 처리할 작업은 실시간 알림으로 알려 드립니다."});
        EXACT.put("第 1 步：部署你的服务", new String[]{"Step 1: Deploy your server", "第 1 步：部署你的服務", "ステップ 1：サーバーを用意", "1단계: 서버 배포"});
        EXACT.put("在一台常开的电脑或服务器上运行 Monitor 服务，并通过 HTTPS 地址访问。所有数据只保存在你自己的服务器上。", new String[]{"Run the Monitor service on an always-on computer or server and reach it over HTTPS. All data stays on your own server.", "在一台常開的電腦或伺服器上執行 Monitor 服務，並透過 HTTPS 位址存取。所有資料只保存在你自己的伺服器上。", "常時稼働の PC またはサーバーで Monitor サービスを動かし、HTTPS でアクセスします。データはすべてご自身のサーバーにのみ保存されます。", "항상 켜져 있는 컴퓨터나 서버에서 Monitor 서비스를 실행하고 HTTPS로 접속하세요. 모든 데이터는 본인 서버에만 저장됩니다."});
        EXACT.put("第 2 步：安装电脑端", new String[]{"Step 2: Install the desktop app", "第 2 步：安裝電腦端", "ステップ 2：デスクトップ版をインストール", "2단계: 데스크톱 앱 설치"});
        EXACT.put("在每台写代码的 Windows 或 Mac 上下载 Monitor 桌面端，并填写同一个服务器地址。", new String[]{"Download the Monitor desktop app on every Windows PC or Mac you code on, and enter the same server address.", "在每台寫程式的 Windows 或 Mac 上下載 Monitor 桌面端，並填寫同一個伺服器位址。", "コードを書くすべての Windows / Mac に Monitor デスクトップ版をダウンロードし、同じサーバーアドレスを入力します。", "코딩하는 모든 Windows PC나 Mac에 Monitor 데스크톱 앱을 설치하고 같은 서버 주소를 입력하세요."});
        EXACT.put("第 3 步：扫码连接电脑", new String[]{"Step 3: Scan to connect", "第 3 步：掃碼連線電腦", "ステップ 3：QR で PC を接続", "3단계: QR로 컴퓨터 연결"});
        EXACT.put("在电脑端打开配对二维码，用手机扫一下，就会自动填好服务器地址、登录并完成配对。", new String[]{"Open the pairing QR code on your computer and scan it with your phone — the server address, sign-in and pairing are all handled for you.", "在電腦端開啟配對 QR Code，用手機掃一下，就會自動填好伺服器位址、登入並完成配對。", "PC でペアリング用 QR コードを表示し、スマホで読み取るだけ。サーバーアドレスの入力、サインイン、ペアリングまで自動で進みます。", "컴퓨터에서 페어링 QR 코드를 열고 휴대폰으로 스캔하세요. 서버 주소 입력, 로그인, 페어링까지 자동으로 진행됩니다."});
        EXACT.put("手动输入服务器地址", new String[]{"Enter Server Address Manually", "手動輸入伺服器位址", "サーバーアドレスを手動入力", "서버 주소 직접 입력"});
        EXACT.put("在电脑端打开 Monitor 配对二维码，扫一下即可完成设置", new String[]{"Open the Monitor pairing QR code on your computer and scan it to finish setup", "在電腦端開啟 Monitor 配對 QR Code，掃一下即可完成設定", "PC で Monitor のペアリング QR コードを表示し、読み取るだけで設定完了", "컴퓨터에서 Monitor 페어링 QR 코드를 열고 스캔하면 설정이 끝납니다"});
        EXACT.put("地址已保存，正在重新启动 Monitor…", new String[]{"Address saved. Restarting Monitor…", "位址已儲存，正在重新啟動 Monitor…", "アドレスを保存しました。Monitor を再起動しています…", "주소를 저장했습니다. Monitor를 다시 시작하는 중…"});
        EXACT.put("立即重新启动", new String[]{"Restart Now", "立即重新啟動", "今すぐ再起動", "지금 다시 시작"});
        EXACT.put("连接到这台电脑的服务？", new String[]{"Connect to this computer's server?", "連線到這台電腦的服務？", "この PC のサーバーに接続しますか？", "이 컴퓨터의 서버에 연결할까요?"});
        EXACT.put("确认后会自动重启并打开登录，登录完成后继续配对这台电脑", new String[]{"Monitor will restart and open sign-in, then continue pairing this computer.", "確認後會自動重新啟動並開啟登入，登入完成後繼續配對這台電腦", "確認すると自動で再起動してサインインを開き、完了後にこの PC のペアリングを続けます", "확인하면 자동으로 다시 시작해 로그인을 열고, 로그인 후 이 컴퓨터 페어링을 이어갑니다"});
        EXACT.put("连接并登录", new String[]{"Connect & Sign In", "連線並登入", "接続してサインイン", "연결 후 로그인"});
        EXACT.put("填写你部署的 Monitor 地址，例如 monitor.example.com", new String[]{"Enter your Monitor server address, e.g. monitor.example.com", "填寫你部署的 Monitor 位址，例如 monitor.example.com", "Monitor サーバーのアドレスを入力（例：monitor.example.com）", "배포한 Monitor 주소를 입력하세요 (예: monitor.example.com)"});
        EXACT.put("保存并登录", new String[]{"Save & Sign In", "儲存並登入", "保存してサインイン", "저장 후 로그인"});
        EXACT.put("没有识别到 Monitor 服务地址，请扫描电脑端的配对二维码", new String[]{"No Monitor server found in this code. Scan the pairing QR code on your computer.", "沒有辨識到 Monitor 服務位址，請掃描電腦端的配對 QR Code", "Monitor のサーバーアドレスが見つかりません。PC のペアリング QR コードを読み取ってください", "Monitor 서버 주소를 찾지 못했습니다. 컴퓨터의 페어링 QR 코드를 스캔하세요"});
        EXACT.put("登录成功，请确认要连接的电脑", new String[]{"Signed in. Confirm the computer to connect.", "登入成功，請確認要連接的電腦", "サインインしました。接続する PC を確認してください", "로그인되었습니다. 연결할 컴퓨터를 확인하세요"});
        EXACT.put("一切就绪", new String[]{"You're all set", "一切就緒", "準備完了", "모든 준비 완료"});
        EXACT.put("扫一下电脑端显示的二维码即可开始；也可以先体验演示模式，无需服务器即可浏览全部功能。", new String[]{"Scan the QR code shown on your computer to begin, or try Demo Mode to explore every feature without a server.", "掃一下電腦端顯示的 QR Code 即可開始；也可以先體驗展示模式，無需伺服器即可瀏覽全部功能。", "PC に表示された QR コードを読み取れば開始できます。デモモードならサーバーなしで全機能を試せます。", "컴퓨터에 표시된 QR 코드를 스캔하면 시작됩니다. 데모 모드로 서버 없이 모든 기능을 둘러볼 수도 있습니다."});
        EXACT.put("第 2 步：连接这台电脑", new String[]{"Step 2: Connect this computer", "第 2 步：連線這台電腦", "ステップ 2：この PC を接続", "2단계: 이 컴퓨터 연결"});
        EXACT.put("填写服务器地址后，登录页会显示二维码。用手机 Monitor 扫一下即可登录并连接这台电脑；手机首次使用时也会自动填好服务器地址。", new String[]{"After you enter the server address, the sign-in page shows a QR code. Scan it with Monitor on your phone to sign in and connect this computer — a new phone fills in the server address automatically.", "填寫伺服器位址後，登入頁會顯示 QR Code。用手機 Monitor 掃一下即可登入並連接這台電腦；手機首次使用時也會自動填好伺服器位址。", "サーバーアドレスを入力するとサインイン画面に QR コードが表示されます。スマホの Monitor で読み取ればサインインしてこの PC を接続できます。初めてのスマホでもサーバーアドレスは自動入力されます。", "서버 주소를 입력하면 로그인 화면에 QR 코드가 표시됩니다. 휴대폰 Monitor로 스캔하면 로그인하고 이 컴퓨터를 연결합니다. 처음 쓰는 휴대폰도 서버 주소가 자동으로 입력됩니다."});
        EXACT.put("第 3 步：安装手机 App", new String[]{"Step 3: Install the phone app", "第 3 步：安裝手機 App", "ステップ 3：スマホアプリをインストール", "3단계: 휴대폰 앱 설치"});
        EXACT.put("在 Android 手机上安装 Monitor，随时接收实况通知，远程回复与审批。", new String[]{"Install Monitor on your Android phone for live notifications, remote replies and approvals.", "在 Android 手機上安裝 Monitor，隨時接收實況通知，遠端回覆與審批。", "Android スマホに Monitor を入れると、ライブ通知の受信やリモート返信・承認ができます。", "Android 휴대폰에 Monitor를 설치하면 실시간 알림을 받고 원격으로 답장·승인할 수 있습니다."});
        EXACT.put("填写服务器地址即可开始使用。之后可随时在「我的 → 帮助与反馈」重新打开本引导。", new String[]{"Enter your server address to begin. You can reopen this guide anytime from Account → Help & Feedback.", "填寫伺服器位址即可開始使用。之後可隨時在「我的 → 幫助與回饋」重新開啟本引導。", "サーバーアドレスを入力すれば利用開始です。このガイドは「アカウント → ヘルプとフィードバック」からいつでも再表示できます。", "서버 주소를 입력하면 바로 시작할 수 있습니다. 이 가이드는 '계정 → 도움말 및 피드백'에서 언제든 다시 열 수 있습니다."});
        EXACT.put("一部手机或浏览器，随时掌握每台电脑上的 AI 编程任务。", new String[]{"Follow AI coding tasks on every computer from your phone or browser.", "一支手機或瀏覽器，隨時掌握每台電腦上的 AI 程式設計任務。", "スマホやブラウザから、すべての PC の AI コーディングタスクを把握できます。", "휴대폰이나 브라우저로 모든 컴퓨터의 AI 코딩 작업을 확인하세요."});
        EXACT.put("部署你的服务", new String[]{"Deploy your server", "部署你的服務", "サーバーを用意", "서버 배포"});
        EXACT.put("在一台常开的电脑或服务器上运行 Monitor 服务，并通过 HTTPS 地址访问。", new String[]{"Run the Monitor service on an always-on computer or server, reachable over HTTPS.", "在一台常開的電腦或伺服器上執行 Monitor 服務，並透過 HTTPS 位址存取。", "常時稼働の PC またはサーバーで Monitor サービスを動かし、HTTPS でアクセスします。", "항상 켜져 있는 컴퓨터나 서버에서 Monitor 서비스를 실행하고 HTTPS로 접속하세요."});
        EXACT.put("安装电脑端", new String[]{"Install the desktop app", "安裝電腦端", "デスクトップ版をインストール", "데스크톱 앱 설치"});
        EXACT.put("在每台写代码的 Windows 或 Mac 上安装 Monitor 桌面端，填写同一个服务器地址。", new String[]{"Install the Monitor desktop app on each Windows PC or Mac you code on, using the same server address.", "在每台寫程式的 Windows 或 Mac 上安裝 Monitor 桌面端，填寫同一個伺服器位址。", "コードを書く各 Windows / Mac に Monitor デスクトップ版を入れ、同じサーバーアドレスを入力します。", "코딩하는 각 Windows PC나 Mac에 Monitor 데스크톱 앱을 설치하고 같은 서버 주소를 입력하세요."});
        EXACT.put("用手机 Monitor 点「扫一扫」，扫描电脑端显示的二维码即可完成配对。", new String[]{"Tap Scan QR in Monitor on your phone and scan the code shown on the computer to pair.", "用手機 Monitor 點「掃一掃」，掃描電腦端顯示的 QR Code 即可完成配對。", "スマホの Monitor で「QRスキャン」から PC に表示された QR コードを読み取るとペアリング完了です。", "휴대폰 Monitor에서 'QR 스캔'으로 컴퓨터에 표시된 코드를 스캔하면 페어링됩니다."});
        EXACT.put("随时跟进", new String[]{"Follow along anywhere", "隨時跟進", "どこでも確認", "어디서나 확인"});
        EXACT.put("在浏览器或手机上查看任务进度、远程回复与审批。", new String[]{"Check progress, reply and approve from your browser or phone.", "在瀏覽器或手機上檢視任務進度、遠端回覆與審批。", "ブラウザやスマホから進捗確認・返信・承認ができます。", "브라우저나 휴대폰에서 진행 상황을 보고 답장·승인하세요."});
        SUBS = new String[][]{
            {"当前轮停稳后自动发出，遇报错自动熔断", "sends after current turn · auto-halts on error", "本輪停穩後自動發出，遇報錯自動熔斷", "現在のターン完了後に自動送信（エラー時は自動停止）", "현재 턴 완료 후 자동 전송 (오류 시 자동 중단)"},
            {"手机已发送 → 等待电脑接收", "Sent → Waiting for computer", "手機已傳送 → 等待電腦接收", "送信済 → PCの受信待ち", "전송됨 → 컴퓨터 수신 대기"},
            {"手机已发送 → 电脑已收到", "Sent → Received by computer", "手機已傳送 → 電腦已收到", "送信済 → PCが受信", "전송됨 → 컴퓨터 수신 완료"},
            {" 条实时对话与工具执行记录", " stream & tool items", " 條即時對話與工具執行記錄", "件のストリーム項目", "개 실시간 스트림 항목"},
            {"已发送 → 等待电脑接收", "Sent → Waiting for computer", "已傳送 → 等待電腦接收", "送信済 → PCの受信待ち", "전송됨 → 컴퓨터 수신 대기"},
            {"真实剩余比例与重置倒计时", "Live remaining % & reset countdown", "真實剩餘比例與重置倒數", "実測残枠とリセット残り時間", "실제 잔여 비율 및 초기화 카운트다운"},
            {" 条实时对话与工具动态", " live stream & tool items", " 條即時對話與工具動態", " 件のストリーム項目", "개 실시간 스트림 항목"},
            {"已发送 → 电脑已收到", "Sent → Received by computer", "已傳送 → 電腦已收到", "送信済 → PCが受信", "전송됨 → 컴퓨터 수신 완료"},
            {"已记 Token · ", "Recorded Tokens · ", "已記 Token · ", "記録トークン · ", "기록된 토큰 · "},
            {"条任务，当前筛选隐藏了", " tasks · filter hiding ", " 條任務，目前篩選隱藏了 ", "件のタスク・フィルター非表示 ", "개 작업 · 현재 필터로 숨김 "},
            {"近 7 天已归因 ", "7d Attributed ", "近 7 天已歸因 ", "過去7日間の集計 ", "최근 7일 귀속 "},
            {"当前焦点任务（共 ", "Focus Tasks (", "目前焦點任務（共 ", "注目タスク（計 ", "주요 작업 (총 "},
            {"本轮完成后自动接续", "sends after current turn", "本輪完成後自動接續", "現在のターン完了後に自動送信", "현재 턴 완료 후 자동 전송"},
            {"今日 Token：", "Today's Tokens: ", "今日 Token：", "今日のトークン: ", "오늘 토큰: "},
            {"查看完整输出（共 ", "View full output (", "檢視完整輸出（共 ", "全文を表示（計 ", "전체 출력 보기 (총 "},
            {"浏览代码库 · ", "Explored codebase · ", "瀏覽程式碼庫 · ", "コード探索 · ", "코드베이스 탐색 · "},
            {" 个工具官方窗口", " official quota windows", " 個工具官方視窗", " ツールの公式枠", "개 도구 공식 한도"},
            {"最近一次首屏耗时", "Last initial load", "最近一次首屏耗時", "初回読込時間", "최근 초기 로딩"},
            {"最近一次刷新耗时", "Last refresh", "最近一次重新整理耗時", "更新時間", "최근 새로고침"},
            {"✦ 思考 · ", "✦ Reasoning · ", "✦ 思考 · ", "✦ 思考 · ", "✦ 추론 · "},
            {"✓ 执行计划 ", "✓ Plan ", "✓ 執行計畫 ", "✓ 実行プラン ", "✓ 실행 계획 "},
            {"实时推送 · ", "Live SSE · ", "即時推送 · ", "リアルタイム · ", "실시간 · "},
            {"个工具官方窗口", " official quota windows", " 個工具官方視窗", "ツールの公式枠", "개 도구 공식 한도"},
            {"本轮实际使用：", "Model used: ", "本輪實際使用：", "今回使用モデル: ", "이번 턴 사용 모델: "},
            {"电脑 → 服务", "PC → Hub", "電腦 → 服務", "PC → サーバー", "PC → 서버"},
            {"分钟跟踪已结束", "m tracking ended", " 分鐘追蹤已結束", "分間の追跡が終了しました", "분 추적 종료됨"},
            {"消耗超速（余 ", "Overpace (Left ", "消耗超速（餘 ", "超過ペース（残り ", "초과 속도 (잔여 "},
            {"已随回复提交：", "Sent with reply: ", "已隨回覆提交：", "返信に添付: ", "답장과 함께 전송됨: "},
            {"继承电脑模型", "Inherit PC Model", "繼承電腦模型", "PCモデル継承", "PC 모델 유지"},
            {"接力队列 (", "Relay Queue (", "接力佇列 (", "リレーキュー (", "릴레이 대기열 ("},
            {" 台电脑在线", " computers online", " 台電腦在線", " 台のPCがオンライン", "대의 컴퓨터 온라인"},
            {"等值 API", "API Equiv.", "等值 API", "API相当", "동등 API"},
            {"（北京时间）", " (UTC+8)", "（UTC+8）", " (UTC+8)", " (UTC+8)"},
            {"· 部分记录", "· Partial", "· 部分記錄", "· 一部記録", "· 일부 기록"},
            {"✎ 修改 ", "✎ Edit ", "✎ 修改 ", "✎ 編集 ", "✎ 수정 "},
            {"✎ 新建 ", "✎ Create ", "✎ 新增 ", "✎ 新規 ", "✎ 생성 "},
            {"1 个会话", "1 session", "1 個對話", "1 セッション", "1개 세션"},
            {"在线电脑 ", "Online PCs: ", "在線電腦 ", "オンラインPC ", "온라인 PC "},
            {"环境 · ", "Env · ", "環境 · ", "環境 · ", "환경 · "},
            {"活跃任务 ", "Active ", "活躍任務 ", "実行中 ", "활성 "},
            {"无缓存原价", "Uncached", "無快取原價", "キャッシュなし換算", "캐시 미적용 원가"},
            {"个工具在线", " tools online", " 個工具在線", "ツールがオンライン", "개 도구 온라인"},
            {"文件与验证", "Files & Verify", "檔案與驗證", "ファイルと検証", "파일 및 검증"},
            {"本周 · ", "This Week · ", "本週 · ", "今週 · ", "이번 주 · "},
            {"来源 · ", "Source · ", "來源 · ", "ソース · ", "출처 · "},
            {"近 7 天", "7d", "近 7 天", "7日間", "7일"},
            {"最低额度：", "Lowest quota: ", "最低額度：", "最小残枠: ", "최저 한도: "},
            {"活跃项目：", "Active projects: ", "活躍專案：", "進行中プロジェクト: ", "활성 프로젝트: "},
            {"最近记录：", "Last record: ", "最近記錄：", "直近の記録: ", "최근 기록: "},
            {"保存文件：", "Saved file: ", "儲存檔案：", "保存ファイル: ", "저장된 파일: "},
            {"展开输出（", "Expand output (", "展開輸出（", "出力を展開（", "출력 펼치기 ("},
            {"任务来源：", "Sources: ", "任務來源：", "タスク取得元: ", "작업 출처: "},
            {"最近在线 ", "Last online ", "最近在線 ", "最終オンライン: ", "최근 온라인: "},
            {"最近活动 ", "Last active ", "最近活動 ", "最終アクティブ: ", "최근 활동: "},
            {"最高已用 ", "Peak ", "最高已用 ", "最大使用 ", "최대 사용 "},
        {" 项在线", " online", " 項在線", " 件オンライン", "개 온라인"},
        {"7天 ", "7d ", "7天 ", "7日間 ", "7일 "},
        {"共监控 ", "Monitoring ", "共監控 ", "監視中: ", "모니터링: "},
            {"已归因 ", " Attributed ", "已歸因 ", " 集計済 ", " 귀속됨 "},
            {"已查阅 ", "Explored ", "已查閱 ", "閲覧: ", "열람: "},
            {"1 会话", "1 session", "1 對話", "1 セッション", "1 세션"},
            {" 个文件", " files", " 個檔案", " ファイル", "개 파일"},
            {" 台在线", " online", " 台在線", " 台オンライン", "대 온라인"},
            {"端口 :", "Port :", "連接埠 :", "ポート :", "포트 :"},
            {"待处理 ", "Pending ", "待處理 ", "対応待ち ", "대기 중 "},
            {"1 异常", "1 error", "1 異常", "1 エラー", "1 오류"},
            {" 执行中", " running", " 執行中", " 実行中", " 실행 중"},
            {" 已记录", " Recorded", " 已記錄", " の記録", " 기록됨"},
            {"最低余 ", "Lowest ", "最低餘 ", "最小残枠 ", "최저 "},
            {"总输入 ", "Total In ", "總輸入 ", "総入力 ", "총 입력 "},
            {"7 日 ", "7d ", "7 日 ", "7日間 ", "7일 "},
            {"缓存读取", "Cache Read", "快取讀取", "キャッシュ読取", "캐시 읽기"},
            {"缓存写入", "Cache Write", "快取寫入", "キャッシュ書込", "캐시 쓰기"},
            {"缓存命中", "Cache Hit", "快取命中", "キャッシュヒット", "캐시 적중"},
            {"上次剩余", "Last left", "上次剩餘", "前回残り", "이전 잔여"},
            {"上次已用", "Last used", "上次已用", "前回使用", "이전 사용"},
            {"活跃会话", "Active Sessions", "活躍對話", "アクティブセッション", "활성 세션"},
            {"代码变更", "Changes", "程式碼變更", "コード変更", "코드 변경"},
            {"展开对话", "Expand", "展開對話", "展開", "대화 펼치기"},
            {"收起对话", "Collapse", "收起對話", "折りたたむ", "대화 접기"},
            {"接力队列", "Relay Queue", "接力佇列", "リレーキュー", "릴레이 대기열"},
            {"今日记录", "Today", "今日記錄", "本日の記録", "오늘 기록"},
            {"电脑完成", "PC turn done", "電腦完成", "PC完了", "PC 완료"},
            {"服务收到", "Hub received", "服務收到", "サーバー受信", "서버 수신"},
            {"秒后重试", "s until retry", " 秒後重試", "秒後に再試行", "초 후 재시도"},
            {"已跟踪 ", "Tracked ", "已追蹤 ", "追跡時間 ", "추적 시간 "},
            {"记录于 ", "Recorded ", "記錄於 ", "記録: ", "기록 시각: "},
            {"尝试于 ", "Checked ", "嘗試於 ", "確認: ", "확인 시각: "},
            {" 分钟前", "m ago", " 分鐘前", "分前", "분 전"},
            {" 小时前", "h ago", " 小時前", "時間前", "시간 전"},
            {"已收起 ", "Collapsed ", "已收起 ", "折りたたみ済: ", "접힘: "},
            {"查阅 ", "Read ", "查閱 ", "閲覧 ", "열람 "},
            {"个文件", " files", "個檔案", "ファイル", "개 파일"},
            {"全部 ", "All ", "全部 ", "すべて ", "전체 "},
            {"匹配 ", "Matched ", "符合 ", "一致 ", "일치 "},
            {"读取 ", "Read ", "讀取 ", "読取 ", "읽기 "},
            {"搜索 ", "Search ", "搜尋 ", "検索 ", "검색 "},
            {" 异常", " errors", " 異常", " エラー", " 오류"},
            {" 在线", " online", " 在線", " オンライン", " 온라인"},
            {"上次 ", "Last ", "上次 ", "前回 ", "이전 "},
            {"剩余 ", "Left ", "剩餘 ", "残り ", "남음 "},
            {"输入 ", "In ", "輸入 ", "入力 ", "입력 "},
            {"输出 ", "Out ", "輸出 ", "出力 ", "출력 "},
            {"今日 ", "Today ", "今日 ", "今日 ", "오늘 "},
            {"总输入", "Total In", "總輸入", "総入力", "총 입력"},
            {"已归因", "Attributed", "已歸因", "集計済", "귀속됨"},
            {"最低余", "Lowest", "最低餘", "最小残枠", "최저 잔여"},
            {"后重置", " until reset", "後重置", "後にリセット", " 후 초기화"},
            {"待更新", "pending", "待更新", "更新待ち", "대기 중"},
            {"台在线", " online", " 台在線", "台オンライン", "대 온라인"},
            {"个对话", " sessions", " 個對話", "セッション", "개 세션"},
            {"个会话", " sessions", " 個對話", "セッション", "개 세션"},
            {"本轮：", "Current: ", "本輪：", "現在: ", "이번 턴: "},
            {"提交：", "Commit: ", "提交：", "コミット: ", "커밋: "},
            {"目录 ", "Dir ", "目錄 ", "ディレクトリ ", "디렉터리 "},
            {"7 日", "7d", "7 日", "7日間", "7일"},
            {"已查阅", "Read", "已查閱", "閲覧", "열람"},
            {"运行中", "Running", "執行中", "実行中", "실행 중"},
            {"待处理", "Pending", "待處理", "対応待ち", "대기 중"},
            {"张图片", " images", " 張圖片", "枚の画像", "장의 이미지"},
            {"项）", ")", " 項）", " 件）", "개)"},
            {" 项", " items", " 項", " 件", "개"},
            {" 次", " times", " 次", " 回", "회"},
            {" 台", "", " 台", " 台", "대"},
            {"等值", "Equiv.", "等值", "相当", "환산"},
            {"输入", "In", "輸入", "入力", "입력"},
            {"输出", "Out", "輸出", "出力", "출력"},
            {"命中", "Hit", "命中", "ヒット", "적중"},
            {"剩余", "Left", "剩餘", "残り", "남음"},
            {"已用", "Used", "已用", "使用済", "사용됨"},
            {"富余", "Ahead", "富餘", "余裕", "여유"},
            {"偏快", "Behind", "偏快", "超過ペース", "빠름"},
            {"超速", "Overpace", "超速", "超過ペース", "초과 속도"},
            {"会话", " sessions", " 對話", "セッション", "세션"},
            {"今日", "Today", "今日", "今日", "오늘"},
            {"小时", "h", "小時", "時間", "시간"},
            {"分钟", "m", "分鐘", "分", "분"},
            {"文件", "files", "檔案", "ファイル", "파일"},
            {"读取", "Read", "讀取", "読取", "읽기"},
            {"搜索", "Search", "搜尋", "検索", "검색"},
            {"思考", "Reasoning", "思考", "思考", "추론"},
            {"修改", "Edit", "修改", "編集", "수정"},
            {"新建", "Create", "新增", "新規作成", "생성"},
            {"异常", "issue", "異常", "エラー", "오류"},
            {"在线", "online", "在線", "オンライン", "온라인"},
            {"省 ", "Saved ", "省 ", "節約 ", "절감 "},
            {"余 ", "Left ", "餘 ", "残り ", "잔여 "},
            {"行）", " lines)", " 行）", " 行）", "줄)"},
            {"天", "d", "天", "日", "일"},
        };
        String sc = "万与专业东丝丢两严个为举么义乐习书买乱争于云亚产亲亿仅从仓仪们价众优会伟传伤伦伪体余侧俭债倾偿储关兴养内册写军农冲决况冻准凉减几凤凭凯击划刘则刚创删别制剂剑剥剧劝办务动励劲劳势勋区医华协单卖卫却厂厅历厉压厌厕厢厦厨县参双发变叙叠只叶号叹后吓吗听启吴员呛呜咏咙咤咸响哑哗哟唤喷嘘嘱团园围国图圆圣场坏块坚坛坝坞坟坠垄垒垦垫堕墙壮声处备复够头夸夹夺奋奖奥妆妇妈姗娇娱婴婶孙学宁宝实宠审宪宫宽宾寝对寻导寿将尔尘尝尴尽层屉届属屡岁岂岗岚岛岭峡峦崭巅币帅师帐帘带帧帮帱幂干并广庄庆庐库应庙庞废开异弃张弥弯弹强归当录彦彻径忆忏忧怀态怂怃怄怅怆怜总恋恒恳恶恸恹恺恻恼恽悦悫悬悭悯惊惧惨惩惫惬惭惮惯愤愿慑懑懒戏战户执扩扫扬扰抚抛抟抠抡抢护报担拟拢拣拥拦拧拨择挂挚挛挝挞挟挠挡挢挣挤挥挦捞损捡换捣据采掳掴掷掸掺掼揽揿搀搁搂搅携摄摅摆摇摈摊撄撑撵撷撸撺擞攒敌敛数斋斗斩断无旧时旷旸昙昵昼显晋晒晓晔晕晖暂暌暧术朴机杀杂权杆杠条来杨杩杰极构枞枢枣枥枧枨枪枫枭柜柠柽栀栅标栈栉栊栋栌栎栏树栖样栾桠桡桢档桤桥桦桧桨桩梦检棂棱椁椟椠椤椭槛槟槠横樯樱橥橱橹橼檐檩欢欤欧歼殁殇残殒殓殚殡毁毂毕毡氇气氢氩氲汇汉汤汹沟没沣沤沥沦沧沩沪诊词译试诗诚话询该详语误说请诸诺读课谁调谅谈谋谎谐谓谢谨谱谴贝贞负财贡贫货贩贪贯责贮贴贵贬贸费贺贼贾资赋赌赎赏赐赔赖赘赚赛赞赠赢车轨转轮软轰轴轻载轿较辅辆辈辉辑输辖辙边达迁过迈运还这进远违连迟迹适选逊递逻遗遥邮邻郁郑酝酱酿释里针钉钓钙钝钞钟钠钢钥钦钩钮钱钳钻铁铃铅铜铝铠铨铭铮铰铲银铸铺链销锁锂锅锈锋锌锐错锚锡锣锤锥锦锭键锯锰锹锻镀镁镇镊镍镐镑镜镭镰镶长门闪闭问闯闰闲间闷闸闹闺闻闽阀阁阅阉阎阐阔队阳阴阵阶际陆陈陕险随隐难雇雏鸡雾静韧韩韵页顶顷项顺须顽顾顿颁颂预颅领颇颈颊颐频颓颖颗题颜额颠颤风飘飙飞饥饭饮饰饱饲饵饶饺饼饿馆馈馋馒马驭驮驯驰驱驳驴驶驹驻驼驾驿骁骂骄骆骇骋验骏骑骗骚骤鱼鲁鲜鲤鲨鲫鲸鳄鳍鳖鳞鸟鸠鸢鸣鸥鸦鸭鸳鸵鸽鸾鸿鹃鹅鹉鹊鹏鹤鹦鹰麦黄齐齿龄龙龟设计认议讯记讲许论访证评识诉码网络线级约纪纯纲纳纵纷纸纹纺纽练组绅细织终绊绍绎经绑绒结绕绘给绝绞统绣继绩绪续绰绳维绵绷绸综绿缀缄缅缆缇缈缉缎缑缒缓缔缕编缗缘缙缚缛缜缝缟缠缡缢缣缤缥缦缧缨缩缪缫缬缭缮缯缰缱缲缳缴缵";
        String tc = "萬與專業東絲丟兩嚴個為舉麼義樂習書買亂爭於雲亞產親億僅從倉儀們價眾優會偉傳傷倫偽體餘側儉債傾償儲關興養內冊寫軍農沖決況凍準涼減幾鳳憑凱擊劃劉則剛創刪別製劑劍剝劇勸辦務動勵勁勞勢勳區醫華協單賣衛卻廠廳歷厲壓厭廁廂廈廚縣參雙發變敘疊隻葉號嘆後嚇嗎聽啟吳員嗆嗚詠嚨吒鹹響啞嘩喲喚噴噓囑團園圍國圖圓聖場壞塊堅壇壩塢墳墜壟壘墾墊墮牆壯聲處備復夠頭誇夾奪奮獎奧妝婦媽姍嬌娛嬰嬸孫學寧寶實寵審憲宮寬賓寢對尋導壽將爾塵嘗尷盡層屜屆屬屢歲豈崗嵐島嶺峽巒嶄巔幣帥師帳簾帶幀幫幬冪幹並廣莊慶廬庫應廟龐廢開異棄張彌彎彈強歸當錄彥徹徑憶懺憂懷態慫憮慪悵愴憐總戀恆懇惡慟懨愷惻惱惲悅愨懸慳憫驚懼慘懲憊愜慚憚慣憤願懾懣懶戲戰戶執擴掃揚擾撫拋摶摳掄搶護報擔擬攏揀擁攔擰撥擇掛摯攣撾撻挾撓擋撟掙擠揮撏撈損撿換搗據採擄摑擲撣摻摜攬撳攙擱摟攪攜攝攄擺搖擯攤攖撐攆擷擼攛擻攢敵斂數齋鬥斬斷無舊時曠暘曇暱晝顯晉曬曉曄暈暉暫睽曖術樸機殺雜權桿槓條來楊榪傑極構樅樞棗櫪梘棖槍楓梟櫃檸檉梔柵標棧櫛櫳棟櫨櫟欄樹棲樣欒椏橈楨檔榿橋樺檜槳樁夢檢欞稜槨櫝槧欏橢檻檳櫧橫檣櫻櫫櫥櫓櫞簷檁歡歟歐殲歿殤殘殞殮殫殯毀轂畢氈氌氣氫氬氳匯漢湯洶溝沒灃漚瀝淪滄溈滬診詞譯試詩誠話詢該詳語誤說請諸諾讀課誰調諒談謀謊諧謂謝謹譜譴貝貞負財貢貧貨販貪貫責貯貼貴貶貿費賀賊賈資賦賭贖賞賜賠賴贅賺賽贊贈贏車軌轉輪軟轟軸輕載轎較輔輛輩輝輯輸轄轍邊達遷過邁運還這進遠違連遲跡適選遜遞邏遺遙郵鄰鬱鄭醞醬釀釋裡針釘釣鈣鈍鈔鐘鈉鋼鑰欽鉤鈕錢鉗鑽鐵鈴鉛銅鋁鎧銓銘錚鉸鏟銀鑄鋪鏈銷鎖鋰鍋鏽鋒鋅銳錯錨錫鑼錘錐錦錠鍵鋸錳鍬鍛鍍鎂鎮鑷鎳鎬鎊鏡鐳鐮鑲長門閃閉問闖閏閒間悶閘鬧閨聞閩閥閣閱閹閻闡闊隊陽陰陣階際陸陳陝險隨隱難僱雛雞霧靜韌韓韻頁頂頃項順須頑顧頓頒頌預顱領頗頸頰頤頻頹穎顆題顏額顛顫風飄飆飛飢飯飲飾飽飼餌饒餃餅餓館饋饞饅馬馭馱馴馳驅駁驢駛駒駐駝駕驛驍罵驕駱駭騁驗駿騎騙騷驟魚魯鮮鯉鯊鯽鯨鱷鰭鱉鱗鳥鳩鳶鳴鷗鴉鴨鴛鴕鴿鸞鴻鵑鵝鵡鵲鵬鶴鸚鷹麥黃齊齒齡龍龜設計認議訊記講許論訪證評識訴碼網絡線級約紀純綱納縱紛紙紋紡紐練組紳細織終絆紹繹經綁絨結繞繪給絕絞統繡繼績緒續綽繩維綿繃綢綜綠綴緘緬纜緹緲緝緞緱縋緩締縷編緡緣縉縛縟縝縫縞纏縭縊縑繽縹縵縲纓縮繆繅纈繚繕繒韁繾繰繯繳纘";
        for (int i = 0; i < sc.length() && i < tc.length(); i++) S2T.put(sc.charAt(i), tc.charAt(i));
    }

    private MonitorI18n() { }

    public static String[] supportedPreferences() {
        return new String[]{"system", "zh-CN", "en", "zh-TW", "ja", "ko"};
    }

    public static String preferenceLabel(String code) {
        if ("system".equals(code)) return tr("跟随系统");
        if ("en".equals(code)) return "English";
        if ("zh-TW".equals(code)) return "繁體中文";
        if ("ja".equals(code)) return "日本語";
        if ("ko".equals(code)) return "한국어";
        return "简体中文";
    }

    public static String normalizeTag(String raw) {
        if (raw == null || raw.trim().isEmpty() || "system".equalsIgnoreCase(raw.trim())) return "system";
        String lower = raw.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        if (lower.startsWith("zh-tw") || lower.startsWith("zh-hk") || lower.startsWith("zh-mo") || lower.contains("hant")) return "zh-TW";
        if (lower.startsWith("zh")) return "zh-CN";
        if (lower.startsWith("ja")) return "ja";
        if (lower.startsWith("ko")) return "ko";
        if (lower.startsWith("en")) return "en";
        return "en";
    }

    public static String resolveSystemLanguage(Context context) {
        Locale loc = Locale.getDefault();
        try {
            if (context != null && context.getResources() != null) {
                if (Build.VERSION.SDK_INT >= 24 && !context.getResources().getConfiguration().getLocales().isEmpty()) {
                    loc = context.getResources().getConfiguration().getLocales().get(0);
                } else if (context.getResources().getConfiguration().locale != null) {
                    loc = context.getResources().getConfiguration().locale;
                }
            }
        } catch (Throwable ignored) { }
        if (loc == null) return "en";
        String tag = Build.VERSION.SDK_INT >= 21 ? loc.toLanguageTag() : (loc.getLanguage() + "-" + loc.getCountry());
        String norm = normalizeTag(tag);
        return "system".equals(norm) ? "en" : norm;
    }

    public static synchronized void initialize(Context context) {
        runtimeInitialized = true;
        String pref = "system";
        try {
            if (context != null) {
                SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                pref = normalizeTag(sp.getString(KEY_LANG, "system"));
                if ("system".equals(pref) && Build.VERSION.SDK_INT >= 33) {
                    LocaleManager lm = context.getSystemService(LocaleManager.class);
                    if (lm != null && !lm.getApplicationLocales().isEmpty()) {
                        pref = normalizeTag(lm.getApplicationLocales().toLanguageTags());
                    }
                }
            }
        } catch (Throwable ignored) { }
        activePreference = pref;
        activeLanguage = "system".equals(pref) ? resolveSystemLanguage(context) : pref;
        CACHE.clear();
    }

    public static synchronized void setPreference(Context context, String pref) {
        String clean = normalizeTag(pref);
        activePreference = clean;
        try {
            if (context != null) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANG, clean).apply();
                if (Build.VERSION.SDK_INT >= 33) {
                    LocaleManager lm = context.getSystemService(LocaleManager.class);
                    if (lm != null) {
                        lm.setApplicationLocales("system".equals(clean) ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(clean));
                    }
                }
            }
        } catch (Throwable ignored) { }
        activeLanguage = "system".equals(clean) ? resolveSystemLanguage(context) : clean;
        runtimeInitialized = true;
        CACHE.clear();
    }

    public static synchronized void setLanguageForTest(String lang) {
        String clean = normalizeTag(lang);
        activePreference = clean;
        activeLanguage = "system".equals(clean) ? "zh-CN" : clean;
        runtimeInitialized = true;
        CACHE.clear();
    }

    public static String currentPreference() { return activePreference; }
    public static String currentLanguage() { return runtimeInitialized ? activeLanguage : "zh-CN"; }
    public static boolean isZhCn() { return "zh-CN".equals(currentLanguage()); }

    private static boolean containsCjk(String s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    private static int langIndex(String lang) {
        if ("en".equals(lang)) return 0;
        if ("zh-TW".equals(lang)) return 1;
        if ("ja".equals(lang)) return 2;
        if ("ko".equals(lang)) return 3;
        return -1;
    }

    private static String convertUnits(String text, String lang) {
        if ("en".equals(lang)) {
            Matcher mYi = YI_PATTERN.matcher(text);
            StringBuffer sb1 = new StringBuffer();
            while (mYi.find()) {
                try {
                    double v = Double.parseDouble(mYi.group(1)) * 100_000_000.0;
                    String rep = v >= 1_000_000_000.0
                            ? String.format(Locale.US, "%.2fB", v / 1_000_000_000.0).replaceAll("\\.?0+B$", "B")
                            : String.format(Locale.US, "%.0fM", v / 1_000_000.0);
                    mYi.appendReplacement(sb1, Matcher.quoteReplacement(rep));
                } catch (NumberFormatException e) { mYi.appendReplacement(sb1, mYi.group(0)); }
            }
            mYi.appendTail(sb1);
            Matcher mWan = WAN_PATTERN.matcher(sb1.toString());
            StringBuffer sb2 = new StringBuffer();
            while (mWan.find()) {
                try {
                    double v = Double.parseDouble(mWan.group(1)) * 10_000.0;
                    String rep = v >= 1_000_000.0
                            ? String.format(Locale.US, "%.2fM", v / 1_000_000.0).replaceAll("\\.?0+M$", "M")
                            : String.format(Locale.US, "%.1fK", v / 1_000.0).replaceAll("\\.0K$", "K");
                    mWan.appendReplacement(sb2, Matcher.quoteReplacement(rep));
                } catch (NumberFormatException e) { mWan.appendReplacement(sb2, mWan.group(0)); }
            }
            mWan.appendTail(sb2);
            return sb2.toString();
        }
        if ("zh-TW".equals(lang)) return WAN_PATTERN.matcher(YI_PATTERN.matcher(text).replaceAll("$1 億")).replaceAll("$1 萬");
        if ("ja".equals(lang)) return WAN_PATTERN.matcher(YI_PATTERN.matcher(text).replaceAll("$1億")).replaceAll("$1万");
        if ("ko".equals(lang)) return WAN_PATTERN.matcher(YI_PATTERN.matcher(text).replaceAll("$1억")).replaceAll("$1만");
        return text;
    }

    private static String toTraditionalFallback(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            Character mapped = S2T.get(c);
            sb.append(mapped != null ? mapped.charValue() : c);
        }
        return sb.toString();
    }

    public static String tr(String raw) {
        if (raw == null || raw.isEmpty()) return raw == null ? "" : raw;
        String lang = currentLanguage();
        if ("zh-CN".equals(lang) || !containsCjk(raw)) return raw;
        int idx = langIndex(lang);
        if (idx < 0) return raw;
        String cacheKey = lang + "|" + raw;
        String hit = CACHE.get(cacheKey);
        if (hit != null) return hit;

        String trimmed = raw.trim();
        String[] exact = EXACT.get(trimmed);
        if (exact != null) {
            int start = raw.indexOf(trimmed);
            String res = raw.substring(0, start) + exact[idx] + raw.substring(start + trimmed.length());
            CACHE.put(cacheKey, res);
            return res;
        }

        if (raw.indexOf('\n') >= 0) {
            String[] parts = raw.split("\\n", -1);
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) joined.append('\n');
                joined.append(tr(parts[i]));
            }
            String multi = joined.toString();
            CACHE.put(cacheKey, multi);
            return multi;
        }

        String out = convertUnits(raw, lang);
        for (int i = 0; i < SUBS.length; i++) {
            String src = SUBS[i][0];
            if (out.contains(src)) {
                out = out.replace(src, SUBS[i][idx + 1]);
            }
        }
        if ("zh-TW".equals(lang) && containsCjk(out)) {
            out = toTraditionalFallback(out);
        }
        CACHE.put(cacheKey, out);
        return out;
    }

    public static View markRaw(View view) {
        if (view != null) view.setTag(RAW_TAG);
        return view;
    }

    public static void localizeHierarchy(View root) {
        if (root == null || isZhCn()) return;
        if (RAW_TAG.equals(root.getTag())) return;
        CharSequence cd = root.getContentDescription();
        if (cd != null && cd.length() > 0) {
            String tcd = tr(cd.toString());
            if (!tcd.contentEquals(cd)) root.setContentDescription(tcd);
        }
        if (root instanceof EditText) {
            EditText et = (EditText) root;
            CharSequence hint = et.getHint();
            if (hint != null && hint.length() > 0) {
                String th = tr(hint.toString());
                if (!th.contentEquals(hint)) et.setHint(th);
            }
        } else if (root instanceof TextView) {
            TextView tv = (TextView) root;
            if (!tv.isTextSelectable()) {
                CharSequence txt = tv.getText();
                if (txt != null && txt.length() > 0 && txt.length() <= 220) {
                    String tt = tr(txt.toString());
                    if (!tt.contentEquals(txt)) tv.setText(tt);
                }
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0, n = vg.getChildCount(); i < n; i++) {
                localizeHierarchy(vg.getChildAt(i));
            }
        }
    }
}
