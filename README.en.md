# Monitor

<img src="assets/identity/monitor-brand.png" width="128" height="128" alt="Monitor application mark">

A self-hosted companion for Codex, Claude Code and Antigravity desktop tasks across multiple computers. View tasks, available final responses, attachments and usage information from a native Android app, a native Windows or macOS client, or a browser. Authorized native clients can also continue compatible sessions. [Antigravity desktop support](docs/CONNECTORS.md#antigravity-桌面会话) covers status, verified final text and deliverables, observed local token accounting, and `agy acp` continuation, model/thinking-level selection, form elicitation and single-turn approvals when the official `agy` CLI is installed on that computer.

[中文介绍](README.md) · [Android releases](https://github.com/Makabaka-zxh/agent-monitor/releases/latest)

## Highlights

- Multiple Windows / Mac collectors, task filtering, active and archived views.
- Android task search from 1.0.4: match loaded task titles, projects and computer names, combine space-separated terms with existing filters, and clear the query in one tap. Queries stay local; task bodies are not searched.
- Explicit pairing and per-device result/file/reply permissions.
- Native Android UI, profile settings, usage charts and live-notification content previews.
- In-app GitHub release checks, bounded APK downloads, SHA-256 and signer validation, followed by the Android package installer.
- Python service with private SQLite state; optional Google OAuth using your own credentials.

## Run locally

Use Python 3.12 or newer. Create a virtual environment, install `requirements.txt`, then run `python -m agent_monitor`. Open `http://127.0.0.1:8766` on that computer to initialize the account. Configure a certificate-valid HTTPS endpoint before pairing the Android app or remote computers. See [deployment](docs/DEPLOYMENT.md), [collectors](docs/CONNECTORS.md) and [build instructions](docs/BUILDING.md).

## Pairing and device permissions

A computer QR code can request a collector connection, a desktop workbench login, or both. Check the computer name, platform and requested access before confirming. For a collector-only connection, generate the QR code on the source computer with `python -m agent_monitor.remote_agent pair-qr`. A full workbench login grants access to account data and device management. After a server upgrade, a previously approved desktop login that has yet to be claimed needs fresh confirmation. Generate a new QR code if the old one has expired.

| Collector mode | Available to authorized clients |
| --- | --- |
| Status only | Task names, state and available usage. Task output and files stay on the computer. |
| Results and files | Final responses and validated files associated with that turn. Result sync excludes workspace-wide Git changes, including changes from other sessions sharing the same project. |
| Results, files and replies | Continue a compatible idle session and respond to questions or single-operation approval requests issued during a connected turn. |

The server grant and the running collector must both allow the feature. To link Google sign-in, sign in directly in a browser with your Monitor account and verify the Monitor password on the account page.

## Answering a question or approving an operation

Update the server, the source computer's collector and the Android client together. Keep the source computer online with replies enabled and the corresponding tool signed in. Open the pending item on the workbench. An Android approval notification opens the specific request so you can inspect the operation and scope before allowing it once or denying it.

The first receipt covers submission from the phone and the wait for the computer. The computer reports forwarding after writing the decision to the tool channel. An adopted or rejected receipt requires confirmation associated with that request from the tool. Check the task separately for the execution result. Older stored receipts lack the original tool response for retrospective verification. Revoking access blocks decisions that the collector has yet to claim. A decision already claimed may be in flight or executing. Requests visible only in historical logs or already resolved on the computer cannot be answered from the phone. [Supported tools and receipt semantics](docs/mobile-session-controls.md)

## How the reply path was verified

The connector integration tests pair temporary devices to a local Monitor server. The production collector exchanges real HTTP messages with that server, and the tests inspect the decision received by each tool protocol. Scenarios include new and resumed sessions, duplicate submissions, lost responses and revocation. [Connector round-trip tests](tests/test_remote_connector_roundtrip.py)

An additional Android 15 Robolectric check exercised the native controls. A Codex choice, a Claude one-time approval and an Antigravity denial each reached the intended tool exactly once and displayed the forwarding receipt. A fourth case displayed an adopted receipt after a Codex asynchronous choice received a success response for the original turn. This check used loopback transport and offline tool protocol doubles. Physical-device notifications, public-network HTTPS and live provider accounts still require verification in the target environment.

## Platforms and releases

This page describes the main branch. See each release for the features in that build. Android requires API 26+. Windows uses WPF and the macOS client requires macOS 14+. No notarized Mac binary or native iPhone client is included. OEM live-notification support varies; official Xiaomi island/rear-screen authorization is still pending. The content preview is not an OEM rendering guarantee. Earlier network tests observed startup latency and intermittent TLS/timeouts whose root cause remains open. Usage is best-effort, not a billing record.

This repository contains no deployment account, server, private database or signing key. MIT applies to original project code; fonts and vendored dependencies retain their own terms. This application uses MiSans, provided by Xiaomi. Read [third-party notices](THIRD_PARTY_NOTICES.md) before redistribution. This is an independent community project, not an official product of the referenced tool or device vendors.
