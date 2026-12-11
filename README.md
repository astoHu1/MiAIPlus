# <img src="docs/images/module-icon-logo.png" width="48" height="48" alt="MiAIPlus 图标"> MiAIPlus

给超级小爱添加手机操作和 MCP 插件。默认使用小爱当前模型，**无需额外 API**，也可以接入自己的模型服务。

[下载 APK](https://github.com/astoHu1/MiAIPlus/releases) · [配置界面](docs/settings-ui.md) · [验证记录](docs/validation.md)

需要支持 miclaw 的 HyperOS 3+、支持 API 102 的 LSPosed 和超级小爱。模块启动时根据小爱实际提供的接口尝试加载，已适配 **8.2.65.4714、8.2.66.8912、8.3.30.4420 和 8.3.50.9319**。

## 能做什么

- **前台控屏**：打开应用、点击、滑动和输入。通知岛显示进度，随时可以停止。
- **后台控屏**：在虚拟屏里执行任务，主屏可以继续使用。需要给 MiAIPlus 授予 root 权限。
- **MCP 插件**：添加 HTTP MCP 服务，把它的工具交给小爱调用。
- **Eta Agent**：把多步复杂任务、跨应用操作、深度调研、脚本和日志分析交给本机已安装的 [Eta](https://github.com/Mangi-11/Eta)，使用 Eta 自己配置的模型。
- **自定义模型**：保存多套模型配置，支持 Responses、Chat Completions、Anthropic Messages 和 Gemini API。
- **系统提示词**：在「首页 → 对话 → 系统提示词」给小爱追加人设或替换系统提示词，可保存多套方案，默认关闭。详见 [系统提示词页](docs/settings-ui.md#系统提示词页)。

## 开始使用

1. 安装 APK，在 LSPosed 启用 MiAIPlus，保持默认作用域。
2. 打开「插件 → 控屏配置」，开启「启用控屏工具」。规划模型保持「小爱当前模型」。
3. 开启 MiAIPlus 无障碍服务，并允许「后台弹出界面」。API 配置可以留空。
4. 重启小爱，说出具体任务，例如「打开计算器，清空当前结果」。

「插件」页可以分别开关前台和后台控屏。想让任务在虚拟屏执行，告诉小爱「在后台操作」。操作中可展开通知岛停止，结束后点击完成通知返回原对话。

<img src="docs/images/settings-plugins.png" width="320" alt="插件页：内置工具、控屏配置、Termux 配置与 MCP 添加入口">

## 添加 MCP 插件

已安装 Termux 的设备可以在「插件 → Termux 配置 → 自动配置」一键配置，无需手填地址或 Token。此功能需要给 MiAIPlus 授予 root；shell 仍由 Termux 以普通应用身份执行。插件页的「Termux MCP」开关控制工具是否启用。「Termux 配置」页可手动启动服务；「按需启动 Termux」默认关闭，开启后小爱调用工具时可在后台启动 Termux。

命令并行、长输出、后台任务和服务升级方式见 [Termux 执行契约](docs/termux-tools.md)。

1. 打开「插件」，点击「MCP 插件」右侧的「添加」。
2. 填写插件名称、完整服务地址和可选 Token，例如 https://example.com/mcp。
3. 保存后点击「获取工具」，在「工具列表」查看结果，再开启插件。

默认协议为 `2025-11-25`，服务需要旧版时可选择 `2025-06-18`。保存配置不会连接服务器。当前支持 Streamable HTTP 的工具调用；使用实例见 [Plugin 与 MCP 文档](docs/plugin-platform.md)。

## 接入 Eta

MiAIPlus 不修改 Eta，只通过 Eta 的 AgentRuntimeService 接口转发任务。详见 [Eta 外部 Agent](docs/eta-agent.md)。

1. 安装 [Eta](https://github.com/Mangi-11/Eta) 最新发布版（官方签名，版本不低于 3.4.4），并在 Eta 里配置好模型。
2. 打开「插件」，开启「Eta Agent」。未安装或校验不通过时开关不可用，摘要会说明原因。
3. 对小爱说「让 Eta 帮我……」即可委派。只是提到 Eta 不会触发。

「插件 → 控屏配置 → 执行 → 动作协议」选 Eta 后，MiAIPlus 自己的控屏工具不再加载，控屏请求全部转给 Eta。在虚拟屏还是主屏执行由 Eta 自己决定，「规划模型」变灰。

「终端和敏感工具」（含 shell、短信、联系人和系统设置）只在「Eta Agent」开关开启后出现，默认关闭。MiAIPlus 的「操作确认」不作用于 Eta，敏感操作是否确认取决于 Eta 自身。

## 使用自己的模型

在「模型 API」填写服务地址、API 密钥和模型名称，保存后开启「使用外部模型」，再重启小爱或热重载模块。控屏所用模型需要支持图片和工具调用。推理强度按[协议和模型](docs/models-dev.md)提供。

- **Claude**：直连地址填 `https://api.anthropic.com` 或 `https://api.anthropic.com/v1`，也可填服务商提供的 Anthropic 地址。「自动」会将 `claude-*` 模型路由到 Anthropic Messages，无需手动切换即可使用目录中已声明的推理档位。
- **Gemini**：直连地址填 `https://generativelanguage.googleapis.com`，填入 Gemini API 密钥，选择「自动」或「Gemini API」。手动填写账号可用的模型 ID，或点「从服务选择」。官方地址在「自动」下始终使用 Gemini API，路径以 `/openai` 结尾时改用 Chat Completions。其他地址先按 models.dev 收录的服务商协议选择，未收录时仅将无服务商前缀的 `gemini-*` 路由到 Gemini API。推理强度同样来自 models.dev。

如果代理仅支持 OpenAI 兼容协议，请按服务商要求手动选 Responses 或 Chat Completions。Anthropic 或 Gemini 代理需要 Bearer 认证时，在密钥栏填 `Bearer <令牌>`（含空格）。

语音识别、语音合成及米家等服务仍使用原链路。

## 排查问题

在「首页 → 日志」开启「详细日志」，复现后查看记录，或保存／分享 ZIP。默认关闭，不记录截图、页面正文和输入内容。使用外部模型时，日志会记录每次请求的大小和每个工具定义的字节数，便于排查上下文过大。详见 [日志说明](docs/phone-use-logging.md)。

「插件 → 控屏配置 → 操作确认」可选择手动确认、智能判断或自动执行。锁屏、密码、验证码和安全窗口等限制仍然生效。后台虚拟屏不是应用分身，兼容性因设备和应用而异；后台失败会停止任务。

## 构建

需要 JDK 17+、Android SDK platform 37.2 和 build-tools 37.0.0。

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assemblePreview
```

日常试用使用优化的 Preview APK：`app/build/outputs/apk/preview/app-preview.apk`。Debug 用于调试。正式发布包使用发布签名，Preview 使用开发签名，二者不能直接覆盖升级。

GitHub Actions 会在 main 推送和 PR 时运行测试、Lint 与构建，产物在对应运行的 Artifacts。发布流程见 [发布说明](docs/releasing.md)。

## 更多说明

- [文档索引](docs/README.md) · [架构](docs/architecture.md) · [开发指南](AGENTS.md)
- [后台虚拟屏](docs/background-display.md) · [无障碍前置检查](docs/accessibility-guard.md)
- [Eta 外部 Agent](docs/eta-agent.md)
- [API 102 与热重载](docs/api102-migration.md) · [第三方许可](NOTICE)

## 免责声明

LLM 存在不可避免的错误，该插件权限极高，请自行监控设备状况。小米公司和该模块所有贡献者对使用本模块产生的一切后果概不负责。
