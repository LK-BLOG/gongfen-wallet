# 工分记 · v45

面向社区的 Android 工分钱包：成员与社区管理、信用额度、收付款、任务悬赏、工作计时和加密同步。客户端使用 Kotlin / Jetpack Compose；同步后端使用 TypeScript Worker / Durable Objects，可在自己的电脑上运行。

许可证：[GPL-3.0-only](LICENSE)。

Copyright (C) 2026 骆戡及工分记贡献者。

## 当前实现

- 支持多个社区，各自使用独立成员目录、积分和本地数据库。
- 手机保存身份密钥与本地账本，中继传递加密消息、目录、备份与回执。
- 管理员处理成员加入并发布共享目录，其他成员随后同步取得更新。
- 具有信用额度与任务结算。服务端统一余额裁定、并发额度控制尚未实现。
- 尚未实现 P2P、离线双方扫码结算或断网交易最终一致性协议。

两台无 GMS 的 Android 模拟器已通过本机服务器与 HTTPS 隧道完成 0.01 工分收付款。这不代表完整安全审计或真实社区长期运行验证。

## 构建 Android

需要 JDK 17 或兼容版本、Android SDK Platform 35、Build Tools，以及首次下载依赖的网络。最低 Android 8.0（API 26），不依赖 GMS。

用 Android Studio 打开项目并配置 SDK。在本机 `local.properties` 写自己的服务器地址（此文件不提交）：

```properties
relayUrl=https://relay.example.org
localRelayUrl=http://10.0.2.2:8788
```

Windows：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleLocal
```

macOS / Linux 使用 `./gradlew`。APK 位于 `app/build/outputs/apk/local/app-local.apk`，包名 `com.gongfen.wallet.local`。

Windows 建议使用纯英文路径；部分 JDK / Gradle 组合在含中文路径下启动单测时会报 `ClassNotFoundException`。可将项目放到英文路径，或给项目创建目录联接后从该路径运行。

本地构建默认连接模拟器宿主机 `http://10.0.2.2:8788`，允许 HTTP；真机需指定可达的局域网地址或 HTTPS 隧道。普通构建只允许 HTTPS，默认是不可用的示例地址，须配置自己的服务。也可用 `-PrelayUrl=...` 或 `-PlocalRelayUrl=...` 指定。

## 自建同步服务

安装 Node.js 22 或更新兼容版。在 Windows：

```powershell
cd worker
npm ci
.\start-local.ps1
```

默认监听 `0.0.0.0:8788`，数据保存在当前用户的 `gongfen-local-state`。打开 `http://127.0.0.1:8788/health` 检查。

其他系统或只需本机访问：

```sh
cd worker
npm ci
npm run dev -- --persist-to "$HOME/gongfen-local-state"
```

无需登录 Cloudflare 即可本地运行，运行环境仍是 Wrangler / workerd。详见 [本地部署](worker/LOCAL-SERVER.md) 和 [手机联调](worker/PHONE-LOCAL-TEST.md)。

## 目录

| 路径 | 内容 |
| --- | --- |
| `app/` | Android 应用、单元测试和迁移测试 |
| `worker/` | 同步中继、持久化对象与接口测试 |
| `pages-proxy/` | 可选 Pages 转发入口，须配置 `RELAY_HOST` |
| `docs/` | 维护说明与审核交接 |

APK、数据库、服务器状态、截图、密钥及本机配置不纳入源码。参与贡献请读 [CONTRIBUTING.md](CONTRIBUTING.md)。
