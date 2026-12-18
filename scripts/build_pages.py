"""Build the public static site (GitHub Pages) with the legal pages Google Play needs.

The hub serves these pages at its root; GitHub Pages serves them under /<repo>/, so absolute
links are rewritten to relative ones and the server-only deletion form is replaced with a
static explanation (a static host has no account API).
"""
from __future__ import annotations

import pathlib
import re
import shutil
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
WEB = ROOT / "web"
REPO = "https://github.com/Makabaka-zxh/agent-monitor"
SUPPORT = "monitor_support@makabaka.dev"

STATIC_DELETION = f"""<!-- How-to-delete summary (static page: no deletion is executed here) -->
    <section class="card">
<p><strong>删除方式 / How to delete</strong></p>
<p>Agent Monitor: AI Code Hub (Monitor) 由开发者 Makabaka 发布。Makabaka 不运营中心化服务器、不存储任何用户账号；账号与数据只保存在你自己部署的服务器上，本静态页面不会执行删除。请在 App 内打开「我的 → 注销并删除账号」，或在你的服务器上打开 <code>https://&lt;your-server&gt;/account-deletion.html</code> 完成永久删除。</p>
<p>Agent Monitor: AI Code Hub (Monitor) is published by Makabaka. Makabaka operates no centralized server and stores no user accounts; your account and data live only on the server you deploy, and this static page does not delete anything. Delete them in the app under <strong>Account → Delete Account &amp; Data</strong>, or open <code>https://&lt;your-server&gt;/account-deletion.html</code> on your own server.</p>
<p>需要帮助 / Need help: <a href="mailto:{SUPPORT}">{SUPPORT}</a></p>
</section>"""

STATIC_HOST_NOTES = {
    "zh-CN": "<p>Makabaka <strong>不运营任何中心化服务器，也不存储任何用户账号或数据</strong>。您的账号与全部同步数据只保存在<strong>您自己部署的服务器</strong>上。本页是托管在 GitHub Pages 上的静态说明页面，<strong>无法、也不会直接执行删除操作</strong>；删除需在应用内或您自己的服务器上完成。</p>",
    "en": "<p>Makabaka <strong>operates no centralized server and stores no user accounts or data</strong>. Your account and all synced data live only on <strong>the server you deploy yourself</strong>. This page is a static information page hosted on GitHub Pages. It <strong>cannot and does not delete anything itself</strong>. Deletion happens in the app or on your own server.</p>",
    "zh-TW": "<p>Makabaka <strong>不營運任何中心化伺服器，也不儲存任何使用者帳號或資料</strong>。您的帳號與全部同步資料只儲存在<strong>您自行部署的伺服器</strong>上。本頁是託管於 GitHub Pages 的靜態說明頁面，<strong>無法、也不會直接執行刪除</strong>；刪除需在應用程式內或您自己的伺服器上完成。</p>",
    "ja": "<p>Makabaka は<strong>中央サーバーを運用しておらず、ユーザーアカウントやデータを一切保存していません</strong>。アカウントと同期データはすべて<strong>お客様ご自身が運用するサーバー</strong>にのみ保存されます。このページは GitHub Pages 上の静的な案内ページであり、<strong>このページから削除を実行することはできません</strong>。削除はアプリ内、またはご自身のサーバー上で行います。</p>",
    "ko": "<p>Makabaka는 <strong>중앙 서버를 운영하지 않으며 사용자 계정이나 데이터를 전혀 저장하지 않습니다</strong>. 계정과 모든 동기화 데이터는 <strong>사용자가 직접 배포한 서버</strong>에만 저장됩니다. 이 페이지는 GitHub Pages에 호스팅된 정적 안내 페이지이며, <strong>이 페이지에서 직접 삭제를 실행할 수 없습니다</strong>. 삭제는 앱 안에서 또는 사용자 본인의 서버에서 진행합니다.</p>",
}

INDEX = f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Agent Monitor: AI Code Hub (Monitor) — AI coding tasks on every computer, in your pocket</title>
<style>
body{{margin:0;font-family:system-ui,-apple-system,"Segoe UI",sans-serif;background:#0f1115;color:#e8eaf0;line-height:1.6}}
main{{max-width:760px;margin:0 auto;padding:56px 24px}}h1{{font-size:32px;margin:0 0 8px}}p{{color:#aab1c0}}
a{{color:#9cc0ff}}.links a{{display:inline-block;margin:6px 14px 6px 0;padding:10px 16px;border:1px solid #2a3040;border-radius:12px;text-decoration:none}}
</style></head><body><main>
<h1>Agent Monitor: AI Code Hub (Monitor)</h1>
<p>Published by <strong>Makabaka</strong> (<code>com.agentmonitor.live</code>). Follow Codex, Claude Code and Antigravity coding tasks on every computer from your phone. Self-hosted, open source, no ads, no third-party tracking.</p>
<p>由开发者 <strong>Makabaka</strong> 发布。在手机上随时查看每台电脑的 AI 编程任务。自托管、开源、无广告、无第三方追踪。</p>
<div class="links">
<a href="{REPO}/releases/latest">Download desktop app / 下载电脑端</a>
<a href="{REPO}/blob/main/docs/DEPLOYMENT.md">Deployment guide / 部署指南</a>
<a href="privacy.html">Privacy Policy / 隐私政策</a>
<a href="account-deletion.html">Account &amp; data deletion / 账号与数据删除</a>
<a href="mailto:{SUPPORT}">Support / 联系支持</a>
</div>
</main></body></html>
"""


def relativize(html: str) -> str:
    html = html.replace('src="/legal.js"', 'src="legal.js"')
    html = re.sub(r'href="/(privacy|account-deletion)\.html', r'href="\1.html', html)
    return html.replace('href="/"', 'href="./"')


def build(out: pathlib.Path) -> None:
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    privacy = relativize((WEB / "privacy.html").read_text(encoding="utf-8"))
    deletion = relativize((WEB / "account-deletion.html").read_text(encoding="utf-8"))
    deletion, count = re.subn(
        r'(?:<!--[^\n]*-->\s*)?<section class="card">\s*<div id="del-auth-status".*?</section>',
        STATIC_DELETION,
        deletion,
        flags=re.S,
    )
    if count != 1:
        raise SystemExit("account-deletion.html: server deletion form not found")
    for lang, static_p in STATIC_HOST_NOTES.items():
        deletion, note_count = re.subn(
            rf'<p data-host-note="{re.escape(lang)}">.*?</p>',
            static_p,
            deletion,
            flags=re.S,
        )
        if note_count != 1:
            raise SystemExit(f"account-deletion.html: host note for {lang} not found")
    (out / "privacy.html").write_text(privacy, encoding="utf-8")
    (out / "account-deletion.html").write_text(deletion, encoding="utf-8")
    shutil.copy2(WEB / "legal.js", out / "legal.js")
    (out / "index.html").write_text(INDEX, encoding="utf-8")
    (out / ".nojekyll").write_text("", encoding="utf-8")
    for page in ("privacy.html", "account-deletion.html", "index.html"):
        text = (out / page).read_text(encoding="utf-8")
        if re.search(r'(src|href)="/(?!/)', text):
            raise SystemExit(f"{page}: absolute site path left after rewrite")


if __name__ == "__main__":
    build(pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "_site")
