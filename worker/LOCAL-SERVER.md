# 本地同步服务器

现有 Worker / Durable Objects 后端可在自己的电脑上运行，无需 Cloudflare 账户。运行环境仍依赖 Wrangler / workerd。

## Windows

安装 Node.js 22 或更新兼容版后，在 `worker` 执行：

```powershell
npm ci
.\start-local.ps1
```

默认端口 8788，监听 `0.0.0.0`，数据目录为当前用户的 `gongfen-local-state`。支持参数 `-Port`、`-ListenAddress`、`-StateDirectory`。

部分 Windows 环境从项目目录运行 workerd 会遇到 `CreateDirectory: #5`。已验证的绕行方式是使用用户目录内已安装的同版本 Wrangler，通过 `-WranglerLauncher` 指向其 `bin/wrangler.js`。也可在不提交的 `worker/local-server.json` 写入 `{"wranglerLauncher":"C:/path/to/wrangler/bin/wrangler.js"}`。不要修改安全设置或删除数据目录。

健康检查：`Invoke-RestMethod http://127.0.0.1:8788/health`。

## 其他系统

`npm ci` 后运行 `npm run dev -- --persist-to "$HOME/gongfen-local-state"`。局域网访问另加 `--ip 0.0.0.0`。

## 手机接入

可互通的同一网络内使用电脑局域网地址；模拟器使用 `10.0.2.2`。跨网络可用 ngrok HTTPS 隧道，不要求手机和电脑同一局域网。

部署者在本机安装、认证 ngrok，令牌不放入项目。Windows 运行 `./start-tunnel.ps1`；可用 `-ProxyUrl http://127.0.0.1:端口` 指定已有代理，也会使用现有代理环境变量或已启用的 Windows 单地址代理。

把隧道 HTTPS 地址写入应用的 `localRelayUrl` 后构建，或修改已有社区的服务器设置。电脑、服务和隧道须持续运行。免费隧道可能中断，本地开发服务也未具备完整生产运维能力。

## 持久化与测试

停止服务后备份整个持久化目录。重启和升级继续指定原目录，不要删除已有社区数据。

接口测试在独立服务器运行，避免污染现有数据：

```powershell
.\start-local.ps1 -Port 8789 -ListenAddress 127.0.0.1 -StateDirectory "$env:TEMP/gongfen-relay-test"
```

另开终端，在 `worker` 设置 `$env:BASE='http://127.0.0.1:8789'`，执行 `npm test`。

服务器保存加密消息与路由元数据，不是明文余额总账；服务端统一余额裁定、并发额度控制及离线最终结算尚未实现。
