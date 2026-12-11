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

STATIC_DELETION = f"""<section class="card">
<p><strong>删除方式 / How to delete</strong></p>
<p>Monitor 的账号与数据只保存在你自己部署的服务器上。请在 App 内打开「我的 → 注销并删除账号」，或在你的服务器上打开 <code>/account-deletion.html</code> 完成永久删除。</p>
<p>Your Monitor account and data live only on the server you deploy. Delete them in the app under <strong>Account → Delete Account &amp; Data</strong>, or open <code>/account-deletion.html</code> on your own server.</p>
<p>需要帮助 / Need help: <a href="mailto:{SUPPORT}">{SUPPORT}</a></p>
</section>"""

INDEX = f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Monitor — AI coding tasks on every computer, in your pocket</title>
<style>
body{{margin:0;font-family:system-ui,-apple-system,"Segoe UI",sans-serif;background:#0f1115;color:#e8eaf0;line-height:1.6}}
main{{max-width:760px;margin:0 auto;padding:56px 24px}}h1{{font-size:34px;margin:0 0 8px}}p{{color:#aab1c0}}
a{{color:#9cc0ff}}.links a{{display:inline-block;margin:6px 14px 6px 0;padding:10px 16px;border:1px solid #2a3040;border-radius:12px;text-decoration:none}}
</style></head><body><main>
<h1>Monitor</h1>
<p>Follow Codex, Claude Code and Antigravity coding tasks on every computer from your phone. Self-hosted, open source, no ads, no third-party tracking.</p>
<p>在手机上随时查看每台电脑的 AI 编程任务。自托管、开源、无广告、无第三方追踪。</p>
<div class="links">
<a href="{REPO}/releases/latest">Download desktop app / 下载电脑端</a>
<a href="{REPO}/blob/main/docs/DEPLOYMENT.md">Deployment guide / 部署指南</a>
<a href="privacy.html">Privacy Policy / 隐私政策</a>
<a href="account-deletion.html">Account deletion / 账号删除</a>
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
    deletion, count = re.subn(r'<section class="card">\s*<div id="del-auth-status".*?</section>', STATIC_DELETION, deletion, flags=re.S)
    if count != 1:
        raise SystemExit("account-deletion.html: server deletion form not found")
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
