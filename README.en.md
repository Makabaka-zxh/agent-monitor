# Monitor

<p align="left">
  <img src="assets/identity/monitor-brand.png" width="112" height="112" alt="Monitor application mark">
</p>

**Track AI coding sessions, quota pace, and remote approvals across all your computers.**

[![CI](https://github.com/Makabaka-zxh/agent-monitor/actions/workflows/ci.yml/badge.svg)](https://github.com/Makabaka-zxh/agent-monitor/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/Makabaka-zxh/agent-monitor?label=Release)](https://github.com/Makabaka-zxh/agent-monitor/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-466987.svg)](LICENSE)
[![Python 3.12+](https://img.shields.io/badge/Python-3.12%2B-3776AB.svg)](docs/DEPLOYMENT.md)
[![Clients](https://img.shields.io/badge/Clients-Android%20%7C%20Windows%20%7C%20macOS%20%7C%20Web-2E7D6B.svg)](#native-clients)

Monitor is a self-hosted, open-source companion workbench for **Codex**, **Claude Code**, and **Antigravity** desktop tasks across multiple computers. View live task status, verified final responses, turn-associated deliverables, and usage metrics from a **native Android app**, **native Windows WPF client**, **native macOS SwiftUI client**, or **browser**, and continue or start authorized sessions remotely. [Antigravity desktop support](docs/CONNECTORS.md#antigravity-桌面会话) covers status, verified final text and deliverables, observed local token accounting, and `agy acp` continuation, model/thinking-level selection, form elicitation, and single-turn approvals when the official `agy` CLI is installed on that computer.

[中文介绍](README.md) · [Releases](https://github.com/Makabaka-zxh/agent-monitor/releases/latest) · [Deployment](docs/DEPLOYMENT.md) · [Connectors](docs/CONNECTORS.md) · [Session Controls](docs/mobile-session-controls.md) · [Build Guide](docs/BUILDING.md) · [Changelog](CHANGELOG.md) · [Security](SECURITY.md)

---

## Highlights

- **Multi-Computer, Tri-Provider Workbench**: Aggregate sessions from **Codex** (including `.jsonl.zst` logs), **Claude Code**, and **Antigravity** across Windows and Mac hosts, with active/archived filters, a cross-tool **Needs Attention** queue, and local-only multi-keyword task search.
- **Session Continuation, New Remote Tasks & Multimodal Replies**: Continue compatible idle sessions or start new tasks remotely against verified workspace directories; attach up to **3 screenshots or photos** (EXIF-stripped client-side, wiped from SQLite upon claim); select available models, reasoning effort, `Fast` tier, or `Plan` mode; and open verified Tailscale / LAN dev-server previews.
- **Turn-Scoped Deliverables & Privacy**: Render Markdown final answers and download validated deliverables explicitly referenced in that turn, without exposing workspace-wide Git changes from shared project directories.
- **Official Quota Pace & Local Token Ledger**: Track real rolling provider quota windows (including `5h | Weekly` toggles, linear pace markers, and depletion warnings) alongside 90-day local token breakdowns and reset alerts.
- **Hardened Self-Hosted Architecture**: Python 3.12+ FastAPI service with `0700`/`0600` private SQLite storage, `scrypt` password verification, PKCE `S256` native pairing, Keystore / DPAPI / Keychain client credential storage, optional self-configured Google OAuth, and optional `--rate-limit-header` bucket isolation behind local reverse proxies.

---

## Native Clients

| Platform | Overview |
| --- | --- |
| **Android** | Native Java app (API 26+) with MiSans tabular typography, One UI reachability header, optional Liquid Glass surfaces & Bing daily wallpaper, **2×2 / 2×4 / 4×4 home screen widgets**, live tracking notifications (with Android 12+ device-authentication-gated review entry), voice dictation, and SHA-256 + signer-verified in-app GitHub Release updates. |
| **Windows** | Native **WPF desktop app** (.NET 8, single-file `Monitor.exe`) featuring the Nordic Slate family design, 3-column workbench & usage dashboard, adaptive compact always-on-top widget, notification banners, and managed local collector controls, plus a lightweight Python/Tk desktop widget. |
| **macOS** | Native **SwiftUI client** (macOS 14+) and user-level `LaunchAgent` collector scripts with per-origin Keychain isolation, session continuation, approvals, and usage analytics. |
| **Web** | Bundled offline-ready browser workbench for account management, QR pairing confirmation, device permission control, and task inspection. |

---

## Run Locally

Use Python 3.12 or newer. Create a virtual environment, install `requirements.txt`, then run `python -m agent_monitor`. Open `http://127.0.0.1:8766` on that computer to initialize the account (`start.cmd` is also available on Windows). Configure a certificate-valid HTTPS endpoint before pairing the Android app or remote computers. See [deployment](docs/DEPLOYMENT.md), [collectors](docs/CONNECTORS.md), and [build instructions](docs/BUILDING.md).

---

## Pairing and Device Permissions

A computer QR code can request a collector connection, a desktop workbench login, or both. Check the computer name, platform, and requested access before confirming. For a collector-only connection, generate the QR code on the source computer with `python -m agent_monitor.remote_agent pair-qr`. A full workbench login grants access to account data and device management. After a server upgrade, a previously approved desktop login that has yet to be claimed needs fresh confirmation. Generate a new QR code if the old one has expired.

| Collector mode | Available to authorized clients |
| --- | --- |
| Status only | Task names, state, and available usage. Task output and files stay on the computer. |
| Results and files | Final responses and validated files associated with that turn. Result sync excludes workspace-wide Git changes, including changes from other sessions sharing the same project. |
| Results, files and replies | Continue a compatible idle session and respond to questions or single-operation approval requests issued during a connected turn. |

The server grant and the running collector must both allow the feature. To link Google sign-in, sign in directly in a browser with your Monitor account and verify the Monitor password on the account page.

---

## Answering a Question or Approving an Operation

Update the server, the source computer's collector, and the Android client together. Keep the source computer online with replies enabled and the corresponding tool signed in. Open the pending item on the workbench. An Android approval notification opens the specific request so you can inspect the operation and scope before allowing it once or denying it.

The first receipt covers submission from the phone and the wait for the computer. The computer reports forwarding after writing the decision to the tool channel. An adopted or rejected receipt requires confirmation associated with that request from the tool. Check the task separately for the execution result. Revoking access blocks decisions that the collector has yet to claim; a decision already claimed may be in flight or executing. Requests visible only in historical logs or already resolved on the computer cannot be answered from the phone. See [supported tools and receipt semantics](docs/mobile-session-controls.md).

### How the Reply Path Was Verified

The connector integration tests pair temporary devices to a local Monitor server, exchange real HTTP messages through the production collector, and inspect the decision received by each tool protocol across new and resumed sessions, duplicate submissions, lost responses, and revocation ([connector round-trip tests](tests/test_remote_connector_roundtrip.py)). An Android 15 Robolectric check also exercised the native controls across Codex choices, Claude one-time approvals, and Antigravity denials using loopback transport and offline protocol doubles. Physical-device notifications, public-network HTTPS, and live provider accounts still require verification in the target environment.

---

## Platforms, Security & License

This page describes the `main` branch; see each Release for the features in that build. Android requires API 26+, Windows uses WPF (.NET 8), and the macOS client requires macOS 14+ (no notarized Mac binary or native iPhone client is included). OEM live-notification support varies, and official Xiaomi island/rear-screen authorization is still pending. Usage is best-effort, not a billing record.

This repository contains no deployment account, server, private database, or signing key. Report vulnerabilities privately via GitHub **Report a vulnerability** per [SECURITY.md](SECURITY.md). Original code and original project marks are licensed under [MIT](LICENSE); fonts and vendored dependencies retain their own terms. This application uses MiSans, provided by Xiaomi. Read [third-party notices](THIRD_PARTY_NOTICES.md) before redistribution. This is an independent open-source project, not an official product of the referenced tool or device vendors.
