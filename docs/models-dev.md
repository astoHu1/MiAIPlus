# models.dev 推理能力缓存

用户填写服务地址、模型和协议。models.dev 只提供思考强度档位，不配置连接，也不会收到用户配置。选「模型默认」时不发送强度字段。

## 匹配与请求

目录先按服务地址和完整模型 ID 匹配；模型级 `provider` 设置优先。地址未收录时，按协议和完整模型 ID 查参考条目：Anthropic Messages 只查目录里的 `anthropic` 条目。未声明的档位不显示。

档位来自 `reasoning_options` 的 `effort.values`。Chat、Responses 和 Messages 分别发送 `reasoning_effort`、`reasoning.effort`、`output_config.effort`；Qwen、DeepSeek 沿用各自的扩展字段。Claude 在「自动」模式识别为 Anthropic Messages 后，使用同一套目录规则。

## Gemini API 内置档位

Gemini API 不查 models.dev。MiAIPlus 按模型 ID 提供内置档位，非默认档位以小写写入 `generationConfig.thinkingConfig.thinkingLevel`。Gemini 4 的内置设置如下：

| 模型 ID | 推理强度 |
| --- | --- |
| `gemini-4-neon`、`gemini-4-hydrogen` | 模型默认、`low`、`medium`、`high`、`xhigh` |
| `gemini-4-carbon`、`gemini-4-argon`、`gemini-4-argon-cyber-permissive` | 模型默认、`low`、`medium`、`high` |

没有内置规则的模型只显示「模型默认」。

## 缓存与排查

模块在后台刷新 [公开目录](https://models.dev/api.json)，磁盘快照复用 24 小时，刷新失败继续使用上次快照。小爱宿主通过配置 IPC 读取当前策略；排查缓存命中和刷新看 `MiAIPlusModelsDev` 日志。

[验证记录](validation.md) · [数据许可](../third_party/models-dev/README.md)
