# Monitor

<p align="left">
  <img src="assets/identity/monitor-brand.png" width="112" height="112" alt="Monitor 应用标志">
</p>

**跨设备掌握每台电脑上的 AI 编程任务、额度配速与远程交互。**

[![CI](https://github.com/Makabaka-zxh/agent-monitor/actions/workflows/ci.yml/badge.svg)](https://github.com/Makabaka-zxh/agent-monitor/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/Makabaka-zxh/agent-monitor?label=Release)](https://github.com/Makabaka-zxh/agent-monitor/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-466987.svg)](LICENSE)
[![Python 3.12+](https://img.shields.io/badge/Python-3.12%2B-3776AB.svg)](docs/DEPLOYMENT.md)
[![Clients](https://img.shields.io/badge/Clients-Android%20%7C%20Windows%20%7C%20macOS%20%7C%20Web-2E7D6B.svg)](#全平台客户端)

Monitor 是面向个人自托管的开源 AI 编程工作台，将多台 Windows 与 Mac 上的 **Codex**、**Claude Code** 与 **Antigravity** 会话统一汇总到**原生 Android App**、**原生 Windows 桌面端**、**原生 macOS 客户端**与**浏览器**。离开电脑桌后，你可以实时查看任务状态、阅读最终回复与明确关联的配套附件、检查官方额度配速，并在已授权且兼容的电脑会话中远程发图续接、从零启动新任务、回答结构化提问或核对并单次批准操作。

[下载客户端](https://github.com/Makabaka-zxh/agent-monitor/releases/latest) · [部署指南](docs/DEPLOYMENT.md) · [电脑连接器](docs/CONNECTORS.md) · [远程交互说明](docs/mobile-session-controls.md) · [本地构建](docs/BUILDING.md) · [App 内更新](docs/UPDATES.md) · [更新记录](CHANGELOG.md) · [安全说明](SECURITY.md) · [English](README.en.md)

---

## 核心能力

### 1. 多电脑、三工具统一工作台
- **原生三源支持**：同时汇总多台电脑上的 **Codex**（含 `.jsonl.zst` 压缩会话）、**Claude Code** 与 **[Antigravity 桌面会话](docs/CONNECTORS.md#antigravity-桌面会话)**，区分执行中、等待回答、等待批准、本轮结束、异常与归档任务。
- **跨筛选「待处理」直达与本地检索**：首屏集中提示所有在线电脑上等待处理的审批或提问，一键跨工具直达；支持多关键词空格分词检索任务名、项目与电脑名（纯本地过滤，不检索任务正文，也不上传搜索词）。
- **精准错误归类与同步诊断**：细分额度耗尽（`quota_exhausted`）、普通限流、安全策略拦截（`safety_refusal`）、登录失效与网络中断，并提供毫秒级同步链路耗时诊断。

### 2. 远程会话续接、从零新建与单次核对批准
- **同会话续接与从零发起新任务**：除了续接电脑上已空闲的会话，还可直接在手机或原生桌面端选择在线电脑与已验证的历史活跃工作区（通过 24 位摘要标识，拒绝客户端任意路径输入），指定 Codex、Claude Code 或 Antigravity **从零远程启动新任务**。
- **结构化问答与单次操作核对批准**：原生呈现 Codex 异步选择题、Claude `AskUserQuestion` 单选／多选与 Antigravity ACP 表单提问，并在核对完整操作内容与范围后执行单次放行或拒绝（桌面全权限或自动模式会话在远程续接时自动收窄至受控确认边界，绝不静默扩权）。
- **模型偏好直选与真实链路回执**：一屏切换可用模型、思考强度（`默认 / 低 / 中 / 高 / 极高`）、单轮 `Fast` 快速层与 `Plan` 规划模式；操作后按真实执行链路区分已提交、已转交（`电脑已收到`）与工具确认（`已采用 / 已拒绝`）。

### 3. 多模态图片直传、交付结果与开发端口预览
- **截图与照片直传电脑会话**：回复与新建任务支持附带最多 **3 张图片**（客户端自动压缩并剥离 EXIF 元数据，Windows 端支持 `Ctrl + V` 粘贴剪贴板截图；服务端认领后即刻擦除临时字节，电脑端透传至各工具原生多模态接口并在轮次结束后自动清理）。
- **交付结果与附件隐私边界**：原生轻量 Markdown 排版展示最终回复，支持导出 TXT 与本轮明确关联且通过校验的配套交付文件；结果同步**不会**扫描或上传整个 Git 工作区的变动，共用同一项目目录的其他会话也不会因此被附带暴露。
- **本地开发端口感知与一键真机预览**：只读识别项目关联的本地 Web 开发监听端口，自动匹配可达的 Tailscale（`*.ts.net` / `100.64.0.0/10`）或局域网地址一键打开预览；若服务仅绑定 `127.0.0.1`，提供一键填入开放提示词。

### 4. 官方额度配速与本地 Token 账本
- **真实官方滚动额度与配速指针**：按实测接口展示 Codex、Claude Code 与 Antigravity（支持 `5 小时 | 周额度` 双周期切换及模型桶）剩余百分比、下次重置倒计时、**线性时间配速指针**与超速预计耗尽预警；缺失或已到重置时间的窗口自动隐藏，不按套餐名称臆测额度。
- **北京时间 90 天本地 Token 统计与阈值提醒**：增量统计各工具与模型家族的本地 Token 消耗趋势及占比，支持低余量预警与窗口重置恢复通知（明确区分官方滚动额度与本地 Token 账本）。

### 5. 全平台客户端

| 平台 | 形态与特性 |
| --- | --- |
| **Android** | 纯原生 Java 客户端（Android 8.0+），MiSans 等宽数字排版、单手友好折叠大标题、可选三档「液态玻璃」材质与 Bing 每日壁纸；提供 **2×2 / 2×4 / 4×4 桌面小组件**（自动切换最低额度／实时跟踪项目，或固定显示）、系统实况追踪通知（待批时提供需设备解锁验证的「查看并确认」入口与「拒绝」操作）、原生语音口述输入及 GitHub Release 签名校验应用内更新。 |
| **Windows** | 原生 **WPF 桌面客户端**（.NET 8，支持发布单文件 `Monitor.exe`），含完整三栏工作台、环境检查器侧栏、三栏等高用量看板、自适应分页精简置顶小窗、液态玻璃提醒卡片与本机连接器管理；另附零框架 Python/Tk [轻量桌面小组件](docs/desktop-widget.md)。 |
| **macOS** | 原生 **SwiftUI 客户端**（macOS 14+）与用户级 `LaunchAgent` 连接器脚本，支持 Keychain 按服务器隔离存储凭据、工作台续接、远程审批与用量看板。 |
| **Web** | 内置零前端构建依赖的离线静态浏览器工作台，用于账号管理、扫码配对确认、设备同步权限管理与工作台查看。 |

---

## 系统组成

```mermaid
flowchart LR
  subgraph Host["开发电脑 (Windows / macOS / Linux)"]
    T["Codex · Claude Code · Antigravity"]
    C["Monitor 连接器 / 本机采集"]
    T <-->|只读会话日志 · 受控 stdio/ACP 续接| C
  end

  H["自建 Monitor 服务 (FastAPI)"]
  D[("私有 SQLite 状态目录\n0700 / 0600 权限隔离")]

  C <-->|"HTTPS · 独立设备配对令牌"| H
  H --> D

  P["Android 原生 App & 小组件"] <-->|"HTTPS · PKCE S256 授权"| H
  K["Windows WPF 原生桌面端"] <-->|"HTTPS · PKCE S256 授权"| H
  M["macOS SwiftUI 原生客户端"] <-->|"HTTPS · PKCE S256 授权"| H
  W["同源 Web 工作台"] <-->|"Strict Cookie + CSRF"| H
  G["本仓库 GitHub Release"] -->|"HTTPS · SHA-256 + 签名证书校验"| P
```

自建 Python 服务保存账号、配对与同步授权边界，各 AI 编程工具的账号仍保留在你自己的开发电脑上。

---

## 快速开始

需要 **Python 3.12+**。克隆仓库后在根目录运行：

```sh
python -m venv .venv
# macOS / Linux: source .venv/bin/activate
# Windows PowerShell: .venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
python -m agent_monitor
```

在运行服务的电脑上打开 `http://127.0.0.1:8766`，建立自己的 Monitor 账号（Windows 也可使用根目录的 `start.cmd`）。首次初始化仅限在服务主机本机直连完成。

手机与跨网设备连接需要有效证书的 HTTPS 地址。配置反向代理转发至 `http://127.0.0.1:8766` 后，按 [部署指南](docs/DEPLOYMENT.md) 以 `--public-url https://monitor.example.com` 启动服务（同时支持非 root Docker 部署及可选 `--rate-limit-header` 访客限流分桶）。

在另一台开发电脑配对并先试用仅状态模式：

```sh
python -m agent_monitor.remote_agent pair-qr --server https://monitor.example.com --name "我的电脑"
python -m agent_monitor.remote_agent run --status-only
```

扫描二维码后需要确认连接。结果、文件和回复应按需要逐项开启；详见 [连接器说明](docs/CONNECTORS.md)。

---

## 配对时会授予哪些权限

统一二维码可以同时申请两件事：把这台电脑注册为采集器，以及让这台电脑登录原生工作台。确认前请核对电脑名称、系统平台和页面列出的授权用途。只需要上报任务时，用上方的 `pair-qr` 命令在电脑上生成仅连接采集器的二维码。完整工作台可以查看账号下其他已授权电脑的数据，也可以管理设备。升级后，仍待领取且包含桌面登录的旧批准需要在新版确认页重新确认。若二维码过期，请在电脑上重新生成。

电脑连接后的同步模式决定这台电脑向工作台提供什么：

| 电脑模式 | 可以从其他设备做什么 |
| --- | --- |
| 仅任务状态 | 查看任务名称、运行状态以及可采集的用量。任务正文和附件留在电脑上。 |
| 结果与文件 | 查看最终答复，下载与本轮交付明确关联且通过校验的附件。结果同步不会扫描或上传整个 Git 工作区的改动，共用同一项目目录的其他会话也不会因此附带进来。 |
| 结果、文件与回复 | 在上面两项能力之外，已授权的原生工作台可以续接兼容的空闲会话，并处理该轮工具实际发出的提问或单次批准。 |

服务端权限和电脑连接器的运行模式都要允许相应操作。浏览器用于账号管理、设备确认及工作台查看。使用可选的 Google 登录前，先用 Monitor 账号独立登录浏览器，在账号页验证 Monitor 密码并关联 Google 身份。

---

## 在手机上回答或批准

1. 更新自建服务、任务所在电脑的连接器和 Android 客户端。电脑保持在线，开启「结果、文件与回复」，并在该电脑上登录所用的 AI 工具。
2. 在工作台打开「等待回答」或「等待批准」的任务，查看原问题后选择答案。Android 批准通知提供「查看并确认」入口打开对应请求的详情，核对工具、操作内容和范围后，在页面内选择「仅允许这一次」或「拒绝」。请求已更换、过期或已在电脑上处理时，请刷新查看当前状态。
3. 提交后查看回执。「手机已发送 → 等待电脑接收」涵盖手机正在提交和等待转交的阶段；「电脑已收到」表示连接器已将决定写入执行通道；只有取得原工具的对应确认，才显示「已采用」或「已拒绝」。重试会沿用原决定，执行是否完成请查看任务状态。撤销设备授权会阻止连接器领取尚未交付的决定；已经领取的决定可能正在执行，撤销设备无法收回这次操作。

只有已接入实时控制通道的请求可以回传。仅靠日志发现的桌面会话、被桌面窗口占用的会话，以及无法完整展示范围的权限请求，需在来源电脑处理。详见 [各工具支持情况和回执说明](docs/mobile-session-controls.md)。

### 远程回传验证范围

仓库集成测试会创建临时账号和配对设备，让正式电脑连接器通过本机 HTTP 连到 Monitor 服务，再核对 Codex、Claude Code 和 Antigravity 协议端收到的决定，覆盖首轮新任务、同会话续接、重复提交、回包丢失和设备撤权（见 [连接器回传测试](tests/test_remote_connector_roundtrip.py)）。原生 Android 控制流同时通过了 Android 15 Robolectric 端到端核验（Codex 同步／异步选择、Claude 单次批准与 Antigravity 拒绝均精确单次转交并正确区分回执阶段）；实体手机通知、公网 HTTPS 与真实工具账号仍需在目标部署环境实机验收。

---

## 平台与安装要求

Android 安装包需要 Android 8.0+；Windows 客户端使用 WPF（.NET 8），macOS 客户端需要 macOS 14+（提供源码与构建脚本，不含经过 Apple 公证的安装包）；iPhone 用户可使用浏览器。首页说明对应当前主分支，已发布安装包的功能和版本以对应 Release 说明为准。

Android 更新是完整 APK 升级，需要系统安装确认，保留相同签名下的原有应用数据；项目不动态下载执行补丁，也不会静默安装。三星、OPPO 和小米的系统实况入口按设备品牌呈现，实际支持受系统版本、权限与厂商接入条件限制；**小米官方超级岛／妙想背屏接入尚未完成平台授权**，App 内预览使用示例数据，不代表 OEM 系统卡片已经接入。配额来自各工具可观测的数据，可能延迟或缺失；Token 统计不作为供应商账单证明。

---

## 仓库内容

| 目录 | 内容 |
| --- | --- |
| `agent_monitor/` | FastAPI 同步服务、会话采集、配对、结果／回复、控制通道与用量账本 |
| `web/` | 浏览器工作台和离线静态资源 |
| `android/` | 原生 Java Android App、桌面小组件、测试和构建脚本 |
| `windows/` | 原生 WPF Windows 客户端、测试、连接器管理与单文件构建脚本 |
| `macos/` | SwiftUI 客户端、Swift 测试及用户级连接器工具 |
| `scripts/` | Windows 前台／无窗口公网启动器与自启动脚本 |
| `tests/` | 使用隔离合成数据的服务、连接器回传、安全边界与 UI 测试 |
| `docs/` | 部署、构建、连接器、远程控制和更新说明 |

不包含任何个人账号、数据库、服务地址、OAuth 密钥、应用签名私钥或私人测试日志。发布 ZIP 和 APK 校验值见 Release 的 `SHA256SUMS.txt` 与 `update.json`。

---

## 参与与许可

欢迎通过 [Issues](https://github.com/Makabaka-zxh/agent-monitor/issues) 报告可复现问题，或按 [贡献指南](CONTRIBUTING.md) 与 [本地构建说明](docs/BUILDING.md) 提交修改。涉及漏洞和敏感数据时请遵循 [安全说明](SECURITY.md) 私密报告。

自有代码与原创图形采用 [MIT 许可证](LICENSE)。**MiSans 字体、ZXing、jsQR 等第三方资源各自遵循原许可**，详见 [第三方声明](THIRD_PARTY_NOTICES.md)。本应用使用 MiSans 字体，由小米提供。工具与设备品牌名称仅用于兼容性说明；项目与 OpenAI、Anthropic、Google、小米、OPPO、三星无隶属或背书关系。
