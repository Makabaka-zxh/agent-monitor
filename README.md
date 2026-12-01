# Monitor

<img src="assets/identity/monitor-brand.png" width="128" height="128" alt="Monitor 应用标志">

**在手机上，看到每台电脑的 AI 编程任务。**

Monitor 是面向个人部署的开源工作台，将多台 Windows / Mac 上的 Codex、Claude Code 与 Antigravity 桌面任务汇总到原生 Android App、原生 Windows 客户端、原生 macOS 客户端和浏览器。离开电脑后，可以查看任务状态和可同步的结果，并在已支持且授权的会话中继续回复。

[下载 Android](https://github.com/Makabaka-zxh/agent-monitor/releases/latest) · [部署](docs/DEPLOYMENT.md) · [构建](docs/BUILDING.md) · [App 内更新](docs/UPDATES.md) · [English](README.en.md)

## 可以做什么

- **多电脑工作台**：按 Codex、Claude Code 或 Antigravity 筛选，区分进行中、需要关注和归档任务。[Antigravity 桌面会话](docs/CONNECTORS.md#antigravity-桌面会话)支持状态同步、可确认的最终回复文本与配套交付文件、本地对话日志 Token 用量统计，以及本机安装并登录 `agy` CLI 时的同会话续接、模型与思考强度选择、结构化提问回答和单次批准。
- **任务搜索（1.0.4 起）**：Android 支持按任务名称、项目或电脑名称搜索已加载的列表，多个关键词用空格分开，并与现有筛选组合；不搜索正文，也不上传搜索词。
- **结果与附件**：查看最终答复，下载 TXT 和明确关联的配套文件；按设备授权结果同步和同会话回复。
- **用量与提醒**：查看可采集的当日 Token、每周趋势、会话用量，以及各模型占本地已采集 Token 的比例。官方额度另行显示账号实际提供的窗口和已用百分比，不按套餐名称猜测；无有效读数或已到重置时间的窗口隐藏，真实的 0% 保留。未过期的旧读数会标明“上次已用”，不当作当前额度。两种比例含义不同，Token 统计不代替官方额度。
- **原生 Android 与桌面小组件**：MiSans 字体、原生导航、一扫完成电脑登录与配对、账号资料、跟踪时长滚轮和“直至任务结束”；提供 **2×2、2×4、4×4** 桌面小组件，支持自动切换（空闲显示最低剩余官方额度与下次重置时间或今日 Token，开启跟踪后显示实时项目进度）或固定显示指定内容。
- **Windows / macOS 原生桌面端**：延续 Monitor 家族设计（MiSans 字体、Nordic Slate 配色与统一线条图标），完整提供任务工作台、同会话续接与结构化问答审批、电脑诊断与采集器管理、官方额度与 90 天本地模型 Token 统计，并支持直接生成二维码由手机一扫完成登录与连接。
- **实况内容自定义**：简洁／均衡／丰富预设，六项独立开关，Claude Code / Codex 的展开与锁屏预览。
- **App 内更新**：读取本仓库的正式 GitHub Release，显示说明与进度，校验安装包后交给 Android 确认安装。
- **自己掌握数据**：自建 Python 服务和本地 SQLite，不依赖作者的个人服务。Google 登录是可选功能，需要部署者自己的 OAuth 配置。

## 组成

```mermaid
flowchart LR
  A[Windows / Mac 连接器] -->|HTTPS · 配对凭据| H[自建 Monitor 服务]
  H --> D[(SQLite · 私有状态目录)]
  P[Android 原生 App] <-->|HTTPS · 用户授权| H
  K[Windows 原生客户端] <-->|HTTPS · 用户授权| H
  M[macOS 原生客户端] <-->|HTTPS · 用户授权| H
  W[浏览器] <-->|同源会话| H
  G[本仓库 GitHub Release] -->|匿名读取 · 校验 APK| P
```

连接器读取本机可用的会话与生命周期信息。Monitor 的账号、配对和同步权限由自建服务管理，各 AI 工具的账号仍由各台电脑管理。

## 快速开始

需要 **Python 3.12+**。克隆仓库后在根目录运行：

```sh
python -m venv .venv
# macOS / Linux
source .venv/bin/activate
# Windows PowerShell: .venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
python -m agent_monitor
```

在运行服务的电脑上打开 `http://127.0.0.1:8766`，建立自己的 Monitor 账号。Windows 也可以使用根目录的 `start.cmd`。

手机使用需要正常验证证书的 HTTPS 地址。配置好反向代理后，按 [部署说明](docs/DEPLOYMENT.md) 启动服务，在 App 登录页填写该地址并完成浏览器确认。首次初始化保留在电脑本机进行。

在另一台电脑配对并先试用仅状态模式：

```sh
python -m agent_monitor.remote_agent pair-qr --server https://monitor.example.com --name "我的电脑"
python -m agent_monitor.remote_agent run --status-only
```

扫描二维码后需要确认连接。结果、文件和回复应按需要逐项开启；详见 [连接器说明](docs/CONNECTORS.md)。

## 配对时会授予哪些权限

统一二维码可以同时申请两件事：把这台电脑注册为采集器，以及让这台电脑登录原生工作台。确认前请核对电脑名称、系统平台和页面列出的授权用途。只需要上报任务时，用上方的 `pair-qr` 命令在电脑上生成仅连接采集器的二维码。完整工作台可以查看账号下其他已授权电脑的数据，也可以管理设备。升级后，仍待领取且包含桌面登录的旧批准需要在新版确认页重新确认。若二维码过期，请在电脑上重新生成。

电脑连接后的同步模式决定这台电脑向工作台提供什么。

| 电脑模式 | 可以从其他设备做什么 |
| --- | --- |
| 仅任务状态 | 查看任务名称、运行状态以及可采集的用量。任务正文和附件留在电脑上。 |
| 结果与文件 | 查看最终答复，下载与本轮交付明确关联且通过校验的附件。结果同步不会扫描或上传整个 Git 工作区的改动，共用同一项目目录的其他会话也不会因此附带进来。 |
| 结果、文件与回复 | 在上面两项能力之外，已授权的原生工作台可以续接兼容的空闲会话，并处理该轮工具实际发出的提问或单次批准。 |

服务端权限和电脑连接器的运行模式都要允许相应操作。浏览器用于账号管理、设备确认及工作台查看。使用可选的 Google 登录前，先用 Monitor 账号独立登录浏览器，在账号页验证 Monitor 密码并关联 Google 身份。

## 在手机上回答或批准

1. 更新自建服务、任务所在电脑的连接器和 Android 客户端。电脑保持在线，开启「结果、文件与回复」，并在该电脑上登录所用的 AI 工具。
2. 在工作台打开「等待回答」或「等待批准」的任务。查看原问题后选择答案。Android 批准通知会打开对应请求的详情，核对工具、操作内容和范围后，选择「仅允许这一次」或「拒绝」。请求已更换、过期或已在电脑上处理时，请刷新查看当前状态。
3. 提交后查看回执。「手机已发送 → 等待电脑接收」涵盖手机正在提交和等待转交的阶段。「电脑已收到」表示连接器已将决定写入执行通道。只有取得原工具的对应确认，才显示「已采用」或「已拒绝」。重试会沿用原决定，执行是否完成请查看任务状态。旧版本已保存的回执缺少原工具响应，无法回溯核验。撤销设备授权会阻止连接器领取尚未交付的决定。已经领取的决定可能正在执行，撤销设备无法收回这次操作。

只有已接入实时控制通道的请求可以回传。仅靠日志发现的桌面会话、被桌面窗口占用的会话，以及无法完整展示范围的权限请求，需在来源电脑处理。[各工具支持情况和回执说明](docs/mobile-session-controls.md)

## 远程回传验证到了哪一步

仓库里的集成测试会创建临时账号和配对设备，让正式电脑连接器通过本机 HTTP 连到 Monitor 服务，再核对 Codex、Claude Code 和 Antigravity 协议端收到的决定。用例覆盖首轮新任务、同会话续接、重复提交、回包丢失和设备撤权。[连接器回传测试](tests/test_remote_connector_roundtrip.py)

本次修复还用 Android 15 的 Robolectric 环境从原生界面完成了四次交互。Codex 同步选择、Claude 单次批准和 Antigravity 拒绝都只向对应工具转交了一次，并显示「电脑已收到」。Codex 异步选择在取得与原轮次匹配的成功应答后显示「已采用」。这些测试使用离线工具协议替身和回环传输。实体手机的系统通知、跨公网 HTTPS 和真实工具账号的表现仍需按实际环境验证。

## 平台与安装要求

Android 安装包需要 Android 8.0+。Windows 客户端使用 WPF，macOS 客户端需要 macOS 14+。Mac 用户可从源码构建，目前没有经过 Apple 公证的安装包。iPhone 用户可使用浏览器。首页说明对应当前主分支，已发布安装包的功能和版本以对应 Release 的说明为准。

Android 更新是完整 APK 升级，需要系统安装确认，保留相同签名下的原有应用数据。项目不动态下载执行补丁，也不会静默安装。

三星、OPPO 和小米的系统实况入口按设备品牌呈现；实际支持受系统版本、权限与厂商接入条件限制。**小米官方超级岛／妙想背屏接入尚未完成平台授权**。App 内预览使用示例数据，不代表 OEM 系统卡片已经接入。OPPO 与三星适配代码保留，本版本没有覆盖所有机型。

早期真机测试出现过首请求较慢和连续 TLS / 超时，根因尚未完整定位。不要仅凭一次连接成功判断长期稳定性。配额来自工具可提供的数据，可能延迟或缺失；Token 统计不是账单证明。任务状态也受 CLI 版本、hooks 和后台进程生命周期影响。

## 仓库内容

| 目录 | 内容 |
| --- | --- |
| `agent_monitor/` | 服务、采集、配对、结果／回复、用量 |
| `web/` | 浏览器工作台和离线静态资源 |
| `android/` | 原生 Java Android App、桌面小组件、测试和构建脚本 |
| `windows/` | 原生 WPF Windows 客户端、测试、采集服务与构建脚本 |
| `macos/` | SwiftUI 客户端及用户级连接器工具 |
| `tests/` | 使用合成数据的服务与采集测试 |
| `docs/` | 部署、构建、更新和项目说明 |

不包含作者的账号、数据库、服务地址、OAuth 密钥、应用签名私钥或私人测试日志。发布 ZIP 和 APK 校验值见 Release 的 `SHA256SUMS.txt`。

## 参与与许可

欢迎通过 [Issues](https://github.com/Makabaka-zxh/agent-monitor/issues) 报告可复现问题，或按 [贡献指南](CONTRIBUTING.md) 提交修改。涉及漏洞和敏感数据时请遵循 [安全说明](SECURITY.md)。

原创代码采用 [MIT](LICENSE)。**MiSans 字体、ZXing、jsQR 等资源各自遵循原许可**，详见 [第三方声明](THIRD_PARTY_NOTICES.md)。本应用使用 MiSans 字体，由小米提供。工具名称仅用于兼容性说明；项目与 OpenAI、Anthropic、小米、OPPO、三星无隶属或背书关系。
