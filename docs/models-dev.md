# models.dev 推理能力缓存

用户填写服务地址、模型和协议。models.dev 只提供思考强度档位，不配置连接。选「模型默认」时省略 effort。

## 匹配与请求

先按服务地址和完整模型 ID 查目录；模型级 `provider` 设置优先。地址未收录时，按协议和完整模型 ID 查参考条目：Anthropic Messages 只查目录里的 `anthropic` 条目。未声明的档位不显示。

档位来自 `reasoning_options` 的 `effort.values`。Chat、Responses 和 Messages 分别发送 `reasoning_effort`、`reasoning.effort`、`output_config.effort`；Qwen、DeepSeek 沿用各自的扩展字段。

## 缓存与排查

模块在后台刷新 [公开目录](https://models.dev/api.json)，磁盘快照复用 24 小时，刷新失败继续使用上次快照。小爱宿主通过配置 IPC 读取当前策略；排查缓存命中和刷新看 `MiAIPlusModelsDev` 日志。

[验证记录](validation.md) · [数据许可](../third_party/models-dev/README.md)
