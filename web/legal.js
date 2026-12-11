/* Five-language controller for /privacy.html and /account-deletion.html (CSP script-src 'self' compliant) */
(() => {
  "use strict";
  const STORAGE_KEY = "monitor_lang_pref_v1";
  const SUPPORTED = ["zh-CN", "en", "zh-TW", "ja", "ko"];

  function normalize(raw) {
    if (!raw) return "";
    const lower = String(raw).trim().replace(/_/g, "-").toLowerCase();
    if (lower.startsWith("zh-tw") || lower.startsWith("zh-hk") || lower.startsWith("zh-mo") || lower.includes("hant")) return "zh-TW";
    if (lower.startsWith("zh")) return "zh-CN";
    if (lower.startsWith("ja")) return "ja";
    if (lower.startsWith("ko")) return "ko";
    if (lower.startsWith("en")) return "en";
    return "";
  }

  function detectLanguage() {
    const params = new URLSearchParams(window.location.search);
    const fromQuery = normalize(params.get("lang"));
    if (fromQuery && SUPPORTED.includes(fromQuery)) return fromQuery;
    try {
      const saved = localStorage.getItem(STORAGE_KEY);
      if (saved && saved !== "system") {
        const normSaved = normalize(saved);
        if (SUPPORTED.includes(normSaved)) return normSaved;
      }
    } catch {}
    const nav = (navigator.languages && navigator.languages[0]) || navigator.language || "en";
    return normalize(nav) || "en";
  }

  function applyLanguage(lang) {
    const active = SUPPORTED.includes(lang) ? lang : "en";
    document.documentElement.lang = active;
    document.querySelectorAll("[data-lang-section]").forEach((el) => {
      el.hidden = el.getAttribute("data-lang-section") !== active;
    });
    document.querySelectorAll("[data-lang-btn]").forEach((btn) => {
      const match = btn.getAttribute("data-lang-btn") === active;
      btn.setAttribute("aria-pressed", match ? "true" : "false");
      btn.classList.toggle("active", match);
    });
  }

  const STRINGS = {
    "zh-CN": {
      signedInAs: "当前已登录账号：",
      notSignedIn: "当前浏览器尚未登录此服务器的账号。您可直接在下方登录并一键永久注销，或在手机/桌面客户端「我的 -> 注销并删除账号」中操作。",
      signInBtn: "登录并验证身份",
      deleteBtn: "永久删除账号与全部关联数据",
      confirmCheck: "请先勾选确认框，确认您已知晓此操作不可恢复。",
      deleting: "正在永久清除账号与关联数据…",
      deletedOk: "账号及此服务器上的全部关联数据（会话、配对设备、任务历史、用量记录）已永久删除。",
      loginFail: "登录失败，请检查用户名与密码。",
      deleteFail: "删除请求未能完成："
    },
    "en": {
      signedInAs: "Signed in as: ",
      notSignedIn: "Not currently signed in on this browser. Sign in below to delete your account immediately, or open the app -> Account -> Delete Account & Data.",
      signInBtn: "Sign In to Verify",
      deleteBtn: "Permanently Delete Account & All Data",
      confirmCheck: "Please check the confirmation box first to acknowledge permanent deletion.",
      deleting: "Permanently erasing account and associated data…",
      deletedOk: "Your account and all associated server data (sessions, paired computers, task history, and usage records) have been permanently deleted.",
      loginFail: "Sign-in failed. Please check your username and password.",
      deleteFail: "Deletion failed: "
    },
    "zh-TW": {
      signedInAs: "目前已登入帳號：",
      notSignedIn: "目前瀏覽器尚未登入此伺服器的帳號。您可直接在下方登入並一鍵永久註銷，或在手機/桌面用戶端「我的 -> 註銷並刪除帳號」中操作。",
      signInBtn: "登入並驗證身分",
      deleteBtn: "永久刪除帳號與全部關聯資料",
      confirmCheck: "請先勾選確認方塊，確認您已知曉此操作無法復原。",
      deleting: "正在永久清除帳號與關聯資料…",
      deletedOk: "帳號及此伺服器上的全部關聯資料（工作階段、配對裝置、任務歷史、用量記錄）已永久刪除。",
      loginFail: "登入失敗，請檢查使用者名稱與密碼。",
      deleteFail: "刪除請求未能完成："
    },
    "ja": {
      signedInAs: "ログイン中のアカウント：",
      notSignedIn: "このブラウザでは未ログインです。以下からサインインして即座に削除するか、アプリの「アカウント → アカウントとデータを完全削除」から実行できます。",
      signInBtn: "サインインして本人確認",
      deleteBtn: "アカウントと全データを完全に削除する",
      confirmCheck: "削除が取り消せないことを確認し、チェックボックスをオンにしてください。",
      deleting: "アカウントと関連データを完全に消去しています…",
      deletedOk: "アカウントおよびサーバー上の全関連データ（セッション、接続PC、タスク履歴、使用量記録）を完全に削除しました。",
      loginFail: "サインインに失敗しました。ユーザー名とパスワードを確認してください。",
      deleteFail: "削除に失敗しました："
    },
    "ko": {
      signedInAs: "현재 로그인된 계정: ",
      notSignedIn: "현재 브라우저에 로그인되어 있지 않습니다. 아래에서 로그인하여 즉시 삭제하거나 앱의 '계정 -> 계정 및 데이터 영구 삭제'에서 진행할 수 있습니다.",
      signInBtn: "로그인하여 본인 확인",
      deleteBtn: "계정 및 모든 데이터 영구 삭제",
      confirmCheck: "영구 삭제에 동의하는 확인란을 먼저 선택해 주세요.",
      deleting: "계정과 연결된 모든 데이터를 영구 삭제하는 중…",
      deletedOk: "계정 및 서버의 모든 관련 데이터(세션, 연결된 컴퓨터, 작업 기록, 사용량 데이터)가 영구적으로 삭제되었습니다.",
      loginFail: "로그인에 실패했습니다. 아이디와 비밀번호를 확인하세요.",
      deleteFail: "삭제 요청 실패: "
    }
  };

  let currentLang = "en";
  let csrfToken = "";
  let currentUser = null;

  function msg(key) {
    return (STRINGS[currentLang] || STRINGS.en)[key] || STRINGS.en[key] || "";
  }

  function renderDeletionBox() {
    const statusEl = document.getElementById("del-auth-status");
    const loginForm = document.getElementById("del-login-form");
    const actionBox = document.getElementById("del-action-box");
    const deleteBtn = document.getElementById("del-submit-btn");
    const loginBtn = document.getElementById("del-login-btn");
    if (!statusEl) return;

    if (loginBtn) loginBtn.textContent = msg("signInBtn");
    if (deleteBtn) deleteBtn.textContent = msg("deleteBtn");

    if (currentUser) {
      statusEl.textContent = msg("signedInAs") + (currentUser.display_name || currentUser.username || "Owner");
      if (loginForm) loginForm.hidden = true;
      if (actionBox) actionBox.hidden = false;
    } else {
      statusEl.textContent = msg("notSignedIn");
      if (loginForm) loginForm.hidden = false;
      if (actionBox) actionBox.hidden = true;
    }
  }

  async function refreshSession() {
    if (!document.getElementById("del-auth-status")) return;
    try {
      const resp = await fetch("/api/me", { credentials: "same-origin" });
      if (resp.ok) {
        const data = await resp.json();
        csrfToken = data.csrf_token || "";
        currentUser = data.user || null;
      } else {
        csrfToken = "";
        currentUser = null;
      }
    } catch {
      csrfToken = "";
      currentUser = null;
    }
    renderDeletionBox();
  }

  document.addEventListener("DOMContentLoaded", () => {
    currentLang = detectLanguage();
    applyLanguage(currentLang);

    document.querySelectorAll("[data-lang-btn]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const next = btn.getAttribute("data-lang-btn");
        if (!SUPPORTED.includes(next)) return;
        currentLang = next;
        try { localStorage.setItem(STORAGE_KEY, next); } catch {}
        applyLanguage(next);
        renderDeletionBox();
      });
    });

    const loginForm = document.getElementById("del-login-form");
    const resultEl = document.getElementById("del-result-msg");
    if (loginForm) {
      loginForm.addEventListener("submit", async (ev) => {
        ev.preventDefault();
        if (resultEl) { resultEl.hidden = true; resultEl.textContent = ""; }
        const username = (document.getElementById("del-username")?.value || "").trim();
        const password = document.getElementById("del-password")?.value || "";
        if (!username || !password) return;
        try {
          const resp = await fetch("/api/login", {
            method: "POST",
            credentials: "same-origin",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ username, password, device_name: "Account Deletion Web" })
          });
          if (!resp.ok) {
            if (resultEl) {
              resultEl.hidden = false;
              resultEl.className = "notice error";
              resultEl.textContent = msg("loginFail");
            }
            return;
          }
          const data = await resp.json();
          csrfToken = data.csrf_token || "";
          currentUser = data.user || { username };
          renderDeletionBox();
        } catch (err) {
          if (resultEl) {
            resultEl.hidden = false;
            resultEl.className = "notice error";
            resultEl.textContent = msg("loginFail");
          }
        }
      });
    }

    const deleteBtn = document.getElementById("del-submit-btn");
    if (deleteBtn) {
      deleteBtn.addEventListener("click", async () => {
        const chk = document.getElementById("del-confirm-check");
        if (!chk || !chk.checked) {
          if (resultEl) {
            resultEl.hidden = false;
            resultEl.className = "notice error";
            resultEl.textContent = msg("confirmCheck");
          }
          return;
        }
        deleteBtn.disabled = true;
        if (resultEl) {
          resultEl.hidden = false;
          resultEl.className = "notice";
          resultEl.textContent = msg("deleting");
        }
        try {
          const resp = await fetch("/api/account/delete", {
            method: "POST",
            credentials: "same-origin",
            headers: {
              "Content-Type": "application/json",
              "X-CSRF-Token": csrfToken
            },
            body: JSON.stringify({ confirm: true })
          });
          if (!resp.ok) {
            const errBody = await resp.json().catch(() => ({}));
            throw new Error(errBody.detail || ("HTTP " + resp.status));
          }
          currentUser = null;
          csrfToken = "";
          renderDeletionBox();
          const loginEl = document.getElementById("del-login-form");
          if (loginEl) loginEl.hidden = true;
          if (resultEl) {
            resultEl.hidden = false;
            resultEl.className = "notice success";
            resultEl.textContent = msg("deletedOk");
          }
        } catch (err) {
          if (resultEl) {
            resultEl.hidden = false;
            resultEl.className = "notice error";
            resultEl.textContent = msg("deleteFail") + (err.message || String(err));
          }
        } finally {
          deleteBtn.disabled = false;
        }
      });
    }

    refreshSession();
  });
})();
