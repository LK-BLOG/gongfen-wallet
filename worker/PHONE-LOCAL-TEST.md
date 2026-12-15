# 手机联调

1. 启动服务，用 `/health` 检查。
2. 根目录 `local.properties` 设置 `localRelayUrl`。模拟器可用 `http://10.0.2.2:8788`；真机使用可达的电脑局域网地址或自己的 HTTPS 隧道。
3. 构建 `:app:assembleLocal`，安装 `app/build/outputs/apk/local/app-local.apk`。
4. 手机一创建测试社区，手机二通过邀请加入；管理员同步处理加入，再让成员同步目录。
5. 检查付款人的信用额度，小额付款后核实收款显示、付款流水与确认状态。

不依赖 GMS；模拟器休眠时先唤醒。测试身份、密钥、截图与数据库不提交源码。

局域网访问失败先查设备隔离和防火墙。确需放行时，在管理员 PowerShell 执行：

```powershell
New-NetFirewallRule -DisplayName 'Gongfen Relay LAN' -Direction Inbound -Protocol TCP -LocalPort 8788 -Action Allow -Profile Public -RemoteAddress LocalSubnet
```

这是 PowerShell 命令，Windows sudo 应提升 PowerShell 进程，不能直接把该命令当可执行文件。HTTPS 隧道不要求手机与电脑同一局域网。

HTTP 仅供本地测试构建。不要将已有社区切换到没有其数据的新服务器。
