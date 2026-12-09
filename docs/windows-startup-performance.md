# Windows 启动性能接手

## 批准范围与停止条件

- 从 `fix/windows-startup-perf` 基于 `b74325c` 的三文件补丁继续。主工作树的 dev 分支已有在途改动。所有本轮源码改动放在独立性能工作树。
- 本轮审阅启动恢复、离线回退、账号与标签保活，运行独立目录的 Windows 合成回归。真实登录测试使用明确获准的独立状态目录，保留正式账号和恢复数据。
- 真实登录验收与合成回归通过后提交、同步并合入。用户已确认用现有 Windows build 工作流打包和发布 GitHub Release，并更新现有 Cloudflare Pages 官网与 Windows 应用内更新清单。确认交付可回读后清理本任务的临时工作树，保留恢复与验证证据。

## 计划与进度

| 步骤 | 验收条件 | 状态 |
|---|---|---|
| 1. 接手与代码审阅 | 分支、差异、独立目录核对，审查预热上限及离线切换 | 工作树与 `+88/-33` 差异吻合。GPT-6.2 Astra 只读审查已完成。Windows 单独限流，账户切换中止旧预热，HTTP 错误保留快照，并补交互后草稿保护回归。修正已通过 typecheck、lint、format、build 和 8 项状态单测 |
| 2. 合成回归 | Windows 恢复、离线重连、跨账号切换、按需恢复和登录环境回归通过，报告资源测量范围 | Electron 44.9.1 的 6 项直接相关合成回归通过。4 账号、21 历史标签夹具启动 16 秒内采样峰值 3 视图、7 进程、617 MiB 工作集，首次可输入 309 ms。独立的 1、4、8 个长对话标签的 CPU 与工作集采样已完成，标签均保持加载 |
| 3. 真实登录态 | 在明确获准的隔离目录确认首屏可输入、切换与恢复，记录去标识化耗时和资源 | 通过。复用已有登录的 1 个账号与 6 个标签，切回时沿用原网页实例，正常退出重开后恢复到同一账号、标签和网页 |
| 4. 合入与 Windows 打包 | 已验收源码可回读，包来源与摘要一致，发布范围与批准内容一致 | 通过并已发布。Windows build 48275007335 验收源码 5f26835，29 项界面用例通过。8 个标签在 3 个账号下保活 330369 ms。EXE 与 ZIP 的公开下载和摘要已验证 |
| 5. 接手与清理 | 文档、运行入口、验证结果已保存，临时工作树无未保存内容 | 官网与 Windows 更新入口已回读，源码和接手记录已入库。验收证据保存在本地发布目录 |

## 接手

- 源码入口为 `desktop/src/main/main.ts` 与 `desktop/src/main/state.ts`。Windows 独立合成入口为 `desktop/tests/windows-recovery.e2e.ts`、`desktop/tests/windows-offline-snapshot.e2e.ts` 与 `desktop/tests/recovery.e2e.ts`。
- 用户交接提供了同机路由对照与性能数据。此前相同未登录、21 标签、4 账号夹具的峰值工作集为 3,388.4 MiB 与 839.9 MiB。本次以独立复验的实际覆盖范围判断。
- 最终合成报告为 desktop/release/windows-startup-perf-evidence/2026.12.9/final-local-startup.json。覆盖旧记录恢复、断网快照、HTTP 503 保留原加密记录、慢资源期间可用内容提前显示、用户新输入优先、Windows 冷启预热与账号切换、首文档语言和时区隔离。工作集为进程合计，含共享页。耗时来自单次回环夹具，与真实页面基准是不同测量条件。

- 采用既有 measure-resources.mjs 补测本地长对话。Electron 44.9.1，每页 240 条模拟消息和 6 张本地图，稳态下每种标签数采样 12 次。1、4、8 个标签平均 CPU 分别为 0.30%、0.36%、0.38%，平均进程工作集分别为 493、935、1554 MiB，进程数分别为 5、8、12。采样结束时所有标签均在运行。报告位于 desktop/release/windows-startup-perf-evidence/native-conversation-resources.json。
- 真实验收通过。Electron 44.9.1 使用已获准的旧调试目录，已有会话直接进入。两次打开首次输入框可见分别为 882 ms 和 1064 ms。16 秒采样峰值分别为 1065 MiB 和 1392 MiB 进程工作集。既有真实目录有 1 个账号和 6 个标签。跨账号用独立合成回归验证。脱敏报告为本地 real-startup-e1f66e64a742-{initial,reopen}.json。
- 用户已授权复用此前的独立调试目录。验收记录限耗时、状态与资源。用户确认发布目标包括现有 Cloudflare Pages 以及 Windows App 更新清单，合入、打包和清理在真实验收通过后执行。
- 首次接手时远端 main 的发布基线为 b74325c，v2026.11.22 标签指向实际包源码 90b59e7。现有正式目录和主 dev 工作区没有用于本轮测试。
- Windows 2026.12.9 的本机完整检查通过类型、Lint 和格式校验。单测 119 项通过、1 项跳过，5 项在创建符号链接时收到 Windows EPERM。完整单测与安装相关检查沿用 GitHub Windows build。
- 性能提交 51ae0bb 的 Desktop CI 48267636221 已通过。初次 Windows build 48267696997 在账号标题回归处停止，草稿尚无产物。Windows 预先载入网页时，壳文档的标题曾覆盖已设置的账号标题。已修正并在本机原测试复验通过。离线草稿回归改用目标页键盘输入，保留原断言且连续三次通过。 最终本机 6 项直接相关的 Windows 回归通过。
- 安装迁移脚本与窗口拖动脚本统一使用既有主界面选择器。第二轮验收中，安装迁移脚本误把并行载入的网页当作主界面。源码调整仅涉及验收脚本，原安装与数据保留断言继续运行。
- 第三轮 Windows build 48272300894 的证据显示，登录页关闭用例开始时目标仍在展示离线快照。用例现在等待目标网页实际显示，核对密码控件在目标页出现，并断言撤销关页时产生新文档且没有密码控件。直接回归连续三次通过。
- 发布前的 GitHub 默认分支 main 为 b74325c。Windows build 的完整模式包含安装、覆盖更新、交互和原生保活检查。Cloudflare Pages 的 chatgpt-studio 此前的生产部署 8a87e9e7 来自 b74325c，部署前的 Windows 清单版本为 2026.11.22。

## 发布

- Windows 2026.12.9 的源码已合入 main。已校验 GitHub 上的安装包、免安装 ZIP 和 SHA-256 清单。
- 构建与安装证据见 [Windows build 48275007335](https://github.com/ForceMind/ChatGPT/actions/runs/48275007335)，发布地址为 [Windows 2026.12.9](https://github.com/ForceMind/ChatGPT/releases/tag/v2026.12.9)。
- 官网提交 96a1f7b 已部署到 Cloudflare Pages，生产部署 ID 为 35ba8190-7e51-4756-b919-f60f90912fa4。已回读 [正式官网](https://chatgpt.xincreates.com/) 和 [部署直链](https://35ba8190.chatgpt-studio.pages.dev/)。下载地址和摘要均与发布文件匹配。
- 已用桌面端同一解析器读取 [线上 Windows 更新清单](https://chatgpt.xincreates.com/updates/windows/alpha.yml)，确认从 2026.11.22 可发现 2026.12.9。
- 合入后的 [Desktop CI 48278840041](https://github.com/ForceMind/ChatGPT/actions/runs/48278840041) 已通过。交接证据包含安装包、后台保活和线上回执。

## 项目记忆

- 活动页优先。冷启动尚未实例化的历史标签允许按需恢复。已经创建的视图保留后台运行，账号分区和加密恢复沿用原契约。
- 应用层耗时和代理线路分别取证。本轮交接报告中，Electron 与 Chrome 使用同一条路径。复验记录限耗时、数量及必要状态，不采集凭据、会话完整地址或页面内容。
