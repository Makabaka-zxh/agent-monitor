import importlib.util
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]


def load():
    spec = importlib.util.spec_from_file_location("build_pages", ROOT / "scripts" / "build_pages.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_public_pages_are_static_and_relative(tmp_path):
    out = tmp_path / "site"
    load().build(out)
    names = {p.name for p in out.iterdir()}
    assert {"index.html", "privacy.html", "account-deletion.html", "legal.js", ".nojekyll"} <= names
    deletion = (out / "account-deletion.html").read_text(encoding="utf-8")
    assert "del-auth-status" not in deletion and "del-login-form" not in deletion
    assert "monitor_support@makabaka.dev" in deletion
    privacy = (out / "privacy.html").read_text(encoding="utf-8")
    assert 'src="legal.js"' in privacy and 'href="/' not in privacy
    assert "monitor_support@makabaka.dev" in privacy
    index = (out / "index.html").read_text(encoding="utf-8")
    assert "privacy.html" in index and "releases/latest" in index
