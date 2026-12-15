# 参与工分记

Issue 写明具体问题、复现步骤和预期结果。PR 写明行为改动及实际验证。不要提交数据库、恢复码、身份密钥、隧道令牌、签名文件或本机配置。

Android 检查：`./gradlew :app:testDebugUnitTest :app:assembleLocal`。涉及数据库迁移时，另在模拟器运行 `:app:connectedDebugAndroidTest`。

后端检查：在 `worker` 执行 `npm ci`、`npm run check`。另起独立端口、独立数据目录的服务器，设置 `BASE` 后运行 `npm test`。接口测试会创建社区与成员，别指向正在使用的服务器。

涉及工分、额度、成员权限、密钥的修改，说明断网重试、重复投递与并发行为。贡献按 GPL-3.0-only 许可提供；第三方依赖保留其许可证。引入素材或代码时附来源与许可。

## Issue 原生状态

| 状态 | 使用条件 |
| --- | --- |
| Backlog | 未核实或尚未排期 |
| Todo | 已确认且准备处理 |
| In progress | 已实际开始 |
| In review | 已提交实现，等待审核 |
| Done | 已合入且完成验证 |
| Not planned | 明确不做，说明原因 |
| Duplicate | 指向原始 Issue |

Active 是 Todo、In progress、In review 的集合视图。用原生状态，不用同名标签代替。修改后读回确认。
