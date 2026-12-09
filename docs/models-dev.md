# models.dev 推理能力缓存

用户填写服务地址、模型和协议。models.dev 只提供思考强度档位，不配置连接，也不会收到用户配置。选「模型默认」时不发送强度字段。

## 匹配与请求

目录先按服务地址和完整模型 ID 匹配；模型级 `provider` 设置优先，地址比较时忽略末尾的 `/v1` 或 `/v1beta`。地址未收录时，按协议和完整模型 ID 查参考条目：Anthropic Messages 只查 `anthropic` 条目，Gemini API 只查 `google` 条目（忽略 `models/`、`google/` 前缀）。未声明的档位不显示。

档位来自 `reasoning_options` 的 `effort.values`，只采用该协议对应适配器（`@ai-sdk/openai(-compatible)`、`@ai-sdk/anthropic`、`@ai-sdk/google`）的条目。Chat、Responses、Messages 和 Gemini API 分别发送 `reasoning_effort`、`reasoning.effort`、`output_config.effort` 和 `generationConfig.thinkingConfig.thinkingLevel`；Qwen、DeepSeek 沿用各自的扩展字段。Gemma 等只声明开关的模型保持模型默认。

## 自动协议

「自动」先认官方域名（Anthropic、Gemini），再看目录：服务地址和模型 ID 在目录里由 Anthropic、Google 或 OpenAI 兼容适配器提供时，分别使用 Messages、Gemini API 或 Chat/Responses。目录未收录时才按模型名推断，见 [架构](architecture.md#可选全局主模型替换)。冷启动目录尚未载入时先按模型名推断。

## 缓存与排查

模块在后台刷新 [公开目录](https://models.dev/api.json)，磁盘快照复用 24 小时，刷新失败继续使用上次快照。小爱宿主通过配置 IPC 读取当前策略；排查缓存命中和刷新看 `MiAIPlusModelsDev` 日志。

[验证记录](validation.md) · [数据许可](../third_party/models-dev/README.md)
