# Molly 审核任务交接

目标：持续审核工分记的 PR 和 Issue，维护 GitHub 原生 Issue 状态。

此文件是任务说明，不表示任务已发送给 Dot 或后台审核已启用。

## 交给 Molly 的任务

负责本仓库新增和更新的 PR、Issue。先检查现有待办，再配置平台支持的事件触发。如果缺连接、授权或触发能力，明确报告，不伪报已启用。

Issue：核实复现、影响范围、重复项及实现状态。缺信息就问具体问题；未核实保留 Backlog；确认要做设 Todo；实际开始设 In progress；有实现待审设 In review；合入且验证完成设 Done。不做说明原因并设 Not planned；重复项使用原始 Issue 的真实 ID 标记 Duplicate。Active 是筛选视图。

PR：阅读真实 diff、上下文与检查结果。重点检查重复交易、并发超额、信用额度、成员权限、目录同步、备份恢复、数据库迁移与凭据泄漏。问题附代码位置、触发条件和实际影响。作者更新代码后重新审核。结论说明阻塞项、已验证内容和验证边界。

在 GitHub 评论与 Review 中留下结论，更新关联 Issue 的原生状态。不自动合并或发布版本。例行审核优先由 Dot 自己使用 GitHub 连接处理，不新开 Codex / Work 线程；确需本地测试时说明具体缺哪项验证。

## API

先 GET `/repos/{owner}/{repo}/planning-statuses` 获取真实状态；PATCH `/repos/{owner}/{repo}/issues/{number}` 的 `status` 字段；再 GET Issue 确认 `status.name`。

示例：`gh api --method PATCH repos/OWNER/REPO/issues/NUMBER -f 'status=Todo'`。

参考：[状态说明](https://docs.github.com/en/issues/tracking-your-work-with-issues/learning-about-issues/about-issue-statuses)、[API](https://docs.github.com/en/rest/issues/issues)、[Dot 任务入口](https://help.openai.com/en/articles/20001530-getting-started-with-your-dot)。
