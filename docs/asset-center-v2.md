# 三端资产中心 2.0 与后续路线图

Windows 交互线稿已确认。首批基于 36759a9 发布 Windows x64，后续 macOS 和 Android 的验收记录见下文。沿用网页会话、账号隔离、现有资产索引和发送任务。

## 本次交付与验收

1. 六页交互已接入。点击顶部下载圆环打开浮窗，选择「查看全部下载」进入下载管理。通过任务详情的生成批次进入归档，选中批次后可打开文件夹或整组交给 GPT。
2. 自动归档要求同一账号、会话、回答和可匹配的下载链接或文件名。目录名保留首次归档时间、首个文件名与短标识。来源不足的文件可从「未分类」手动归组。同名文件自动编号。旧目录保持原样，确认归组才移动文件。新目录使用硬链接防止覆盖，需要支持硬链接的文件系统。
3. 普通进度更新在内存中进行，暂停等状态变化写入索引。只能在下载任务仍可续传时继续。退出后未完成任务显示为中断，来源可用时能回到会话重新获取文件。发送前可调整附件，跨账号必须确认，单次最多 20 个文件。
4. [Desktop CI](https://github.com/ForceMind/ChatGPT/actions/runs/49735935215) 和 [Windows build](https://github.com/ForceMind/ChatGPT/actions/runs/49735944617) 在 e16a1e1 通过。Windows 界面测试 30 项通过、17 项跳过。Windows 单测、打包、安装卸载、覆盖升级和 330 秒后台保活检查均通过。新增用例在临时账号中用合成网页验证分段文件下载、暂停继续、同回答同目录、取消发送与手动归组，未触碰真实账号。早期运行发现的确认框底部取消入口和窄窗双标签问题均已修复，原断言通过。

## 发布与交接

2026.12.16 的源码为 5b9378d，[Desktop CI](https://github.com/ForceMind/ChatGPT/actions/runs/49838674356) 已通过。[Windows build](https://github.com/ForceMind/ChatGPT/actions/runs/49840002272) 已通过，界面用例 30 项通过、17 项跳过。安装卸载、覆盖升级与 330 秒后台保活通过。两个发布文件的大小和 SHA-256 均与构建报告一致。

[正式发布与校验清单](https://github.com/ForceMind/ChatGPT/releases/tag/v2026.12.16) · [官网](https://chatgpt.xincreates.com/#download-windows) · [Windows 更新清单](https://chatgpt.xincreates.com/updates/windows/alpha.yml)。本版未签名，免安装版同样可能访问现有账号数据。

官网提交 8c098d3 已部署到 [Cloudflare Pages](https://af63fa83.chatgpt-studio.pages.dev/)。正式域名与部署直链的下载地址、SHA-256 和里程碑均已回读。桌面端解析器确认线上清单与仓库一致，从 2026.12.9 可发现 2026.12.16。

真实网页测试未能确认调试账号的登录状态，未发送消息。真实 ChatGPT 的生成、动态链接下载、图片下载按钮、原回答定位、自动归组和整组发送仍待验证。原研究方案留在原工作区，不上传本地私人路径或未提交草稿。

## macOS 与 Android 同步计划

以 Windows 2026.12.16 的资产中心为基线，保留各设备独立账号空间、既有文件及网页发送确认。Windows 继续使用现有正式包。

1. [视觉效果图](images/assets-v2-platforms-proposal.png)已确认。左侧为 macOS 的生成批次，右侧为 Android 的下载管理。文件名、大小和进度为示例。白色用于内容，浅灰区分选中项和次要操作，黑色强调主要操作和进度，小色点仅标记账号。暂停和失败需有文字说明。
2. [交互线稿](images/assets-v2-platforms-wireflow.png)已确认。macOS 已接入共享实现，Android 已接入 WebView 和 Gecko 的传输与归档。Android 在应用私有目录中按批次分目录，旧记录继续原位读取。暂停只保留有效的原连接，不保存下载链接和登录凭据。Mac 顶栏圆环打开最近任务，Android 从圆环进入下载页。来源可确认时按账号、会话、回答归档，无法确认则保留在未分类，用户确认后才移动。仅可续传的任务提供继续。整组发送前可调整附件，跨账号须明确确认，等待网页确认时不自动重发。
3. [Mac 桌面检查](https://github.com/ForceMind/ChatGPT/actions/runs/49969971268)通过。首轮 Mac 隔离测试发现存储层未启用归组，以及下载按钮挤占窄窗标签宽度。[修复版回归](https://github.com/ForceMind/ChatGPT/actions/runs/49971773279) 40 项通过、7 项跳过，两条原断言均通过。[macOS 2026.12.17](https://github.com/ForceMind/ChatGPT/releases/tag/v2026.12.17) 已发布，安装包和兼容更新包摘要已核对。Android 归档改用应用私有目录内的文件移动，避免设备拒绝建立硬链接。手机工作台 22 项通过。旧筛选误跑的 5 项网络测试要求专用测试包，独立保留。工作台模式已统一手机和平板筛选。[Android 9 与 15 升级](https://github.com/ForceMind/ChatGPT/actions/runs/49973786888)、[账号切换、恢复和附件发送](https://github.com/ForceMind/ChatGPT/actions/runs/49974246173)均通过。原证书签名已核验。设备测试使用模拟器和合成数据，未使用真实账号发送消息。
4. 平板归组用例增加确认弹窗识别和可见性断言后，[手机和平板完整工作台验收](https://github.com/ForceMind/ChatGPT/actions/runs/49978894187)通过。[Android 2026.12.17-1215](https://github.com/ForceMind/ChatGPT/releases/tag/v2026.12.17-1215) 已发布，构建号 3000050。[官网](https://chatgpt.xincreates.com/)已通过 Cloudflare Pages 部署 6f5600a（部署 c0623e2c）。主域名下载地址、摘要、里程碑和三端清单已回读核对，Windows 2026.12.16、macOS 2026.12.17、Android 2026.12.17-1215。桌面清单通过客户端解析。当前网络访问默认 pages.dev 域名返回 451，主域名正常。[桌面 CI](https://github.com/ForceMind/ChatGPT/actions/runs/49981484303) 和 [Android CI](https://github.com/ForceMind/ChatGPT/actions/runs/49981484409) 均已通过。

## 后续路线图

Windows 会话库 1.0 的[三栏视觉方向](images/windows-conversation-library.png)已确认。[导入与异常恢复](images/windows-library-import.png)和[搜索、分支及附件](images/windows-library-reader.png)交互线稿已确认。Windows 候选 2026.12.18-alpha.1 已接入导入、阅读、分支、标签、时间线和全文搜索。每账号使用独立的 SQLite 库及系统加密封装的密钥。记录、附件与检查点逐项采用 AES-256-GCM 加密，全文检索在工作线程解密后匹配，未引入 SQLCipher 或明文索引。8 项合成测试、类型检查、静态检查和构建通过。本机 5 项旧测试无法创建符号链接，完整检查已在 Windows CI 通过。[最终 Windows CI](https://github.com/ForceMind/ChatGPT/actions/runs/50070114292) 对应 1f42a1f，单测 135 项通过、1 项跳过，窗口测试 31 项通过、17 项跳过。合成导入、切换分支、重启搜索、800 和 1000 像素窄窗、安装升级与后台保活均通过。窄窗使用紧凑图标，同时下载和更新时保留双标签及拖动空间。Windows x64 未签名候选安装包在该次构建的 windows-x64-installer 中，已核对来源、工作线程入包及 EXE 的 SHA-256 `9ecceb044b5df81bf4df9be5b594a62d9b449e2ae325759a4a74b1f7e23b6a28`。尚未验证真实个人导出包，未发布到正式更新渠道。默认启动仍进入网页，从顶栏打开会话库。浅灰用于选中状态，黑色强调导入操作，小色点区分账号。先导入用户选择的官方导出包，支持离线阅读、分支切换、全文搜索、时间线和来源附件状态。其后验证已访问会话的增量归档，按账号、会话、回答关联本地文件。原会话续聊须另做可行性验证。历史和项目补齐、知识库检索在来源、授权与完整性可核对后再推进。

[Windows 官方导出引导效果图](images/windows-library-export-guide.png)已确认。沿用白灰弹窗和黑色主按钮，账号色点辅助核对。首次导入显示「如何导出」，已有文件可直接选择。按[官方说明](https://help.openai.com/en/articles/7260999-exporting-your-chatgpt-history-and-data)提示申请、下载时限和账号核对。[导出与导入交互线稿](images/windows-library-export-flow.png)已确认。前往 ChatGPT 使用当前账号，由用户在网页确认申请。已有文件可跳过指引，未完成任务优先显示进度。切换账号后重新选择文件，不扫描下载目录。Windows 2026.12.18-alpha.2 已接入，类型、Lint、格式、构建和 8 项会话库单测通过，[Windows 合成验收与打包](https://github.com/ForceMind/ChatGPT/actions/runs/50100345428)和 [Desktop CI](https://github.com/ForceMind/ChatGPT/actions/runs/50100277797) 均通过。9097837 单测 135 通过、1 跳过，端到端 31 通过、17 跳过，含引导返回、导入确认及重启恢复。已核验归档与 x64 EXE，安装包 SHA-256 为 `cd25c35b593b77ba88a131f2edf91581ddbf201db8b8b54f19c0d6c882d97e6b`。未申请真实导出，未正式发布。

### 会话库 1.0 第一批 · Windows 验收与 macOS、Android 同步

1. Windows 保持 2026.12.18-alpha.2。已复核安装包与上述构建记录的版本、来源和 SHA-256，复用同一源码的 CI 结果。仍需在个人电脑用自选真实导出包核对导入、搜索、分支与重启。增量归档暂缓，试作未并入第一批。
2. macOS 和 Android 视觉方向已确认。静态效果图均使用示例数据，未启动本机浏览器。[macOS 三栏](images/library-v1-macos.png)保留标签与拖动空白；[Android 手机](images/library-v1-android-phone.png)分别显示列表与正文；[Android 平板](images/library-v1-android-tablet.png)横屏并排显示，详情从右上角打开。白底、浅灰选中、黑色主操作，账号色点配文字，缺失附件用灰字说明，错误用暗红文字。
3. 交互线稿已确认。三张图均为静态示例。
   - [导入与恢复](images/library-v1-flow-import.png)｜Mac 从顶栏进入，Android 从「更多」进入。无记录时显示导入入口，未完成的任务优先显示进度。系统文件选择器返回后核对账号与工作区。收起弹窗不取消，暂停可以继续，取消保留已写入记录。文件失效时重新选择同批来源。
   - [Mac 与平板的搜索阅读](images/library-v1-flow-reader.png)｜搜索结果定位到消息所在分支。顶部切换结果，正文下方切换分支。Mac 仅在会话库使用 ⌘ K 搜索本地记录，Esc 从最上层返回。平板横屏从信息按钮打开详情。
   - [手机阅读与附件](images/library-v1-flow-mobile.png)｜手机与窄屏平板逐页返回。阅读页的放大镜回到搜索并聚焦输入框。关闭预览或详情保留分支与阅读位置，返回列表保留搜索与滚动位置。缺失附件显示原因，不自动联网。仅能核对原会话标识时提供返回当前账号网页的入口。
4. macOS 2026.12.31-alpha.1 已接通会话库、⌘ K 和窄窗控件。类型、Lint、格式、14 项本地单测及构建通过。首轮 Mac 回归发现异步加载时搜索快捷键抢先执行、官网校验不兼容 12 月 17 日的精简发布记录。调整监听时机、等待搜索框可见并独立核对精简记录的版本、签名和文件信息。[桌面 CI](https://github.com/ForceMind/ChatGPT/actions/runs/52897131345) 通过。[打包与安装检查](https://github.com/ForceMind/ChatGPT/actions/runs/52897138994)通过，打包流程 26 项界面检查通过、1 项跳过。已从工件清单核对 bdbd7ff、版本号、导入工作线程与前端模块。[ARM64 DMG](https://github.com/ForceMind/ChatGPT/actions/runs/52897138994/artifacts/18302239157) 和 [ZIP](https://github.com/ForceMind/ChatGPT/actions/runs/52897138994/artifacts/18301848638) 为临时签名、未公证的候选包，ZIP 工件中选择 ChatGPT-Studio 文件。[Mac 隔离回归](https://github.com/ForceMind/ChatGPT/actions/runs/52897135641) 41 项通过、7 项跳过，覆盖导入引导、分支切换、重启、⌘ K 聚焦、全文搜索定位和官网检查。
5. Android 已接入手机单页和平板双栏、文件选择、确认、加密存储、暂停恢复、分支阅读、搜索与附件预览，已移除重复的返回图标定义。b023995 的[标准构建](https://github.com/ForceMind/ChatGPT/actions/runs/52896914249)通过单元测试、Lint、Debug、未签名 Release、测试 APK 和应用标识检查。同一提交的 [Gecko 候选](https://github.com/ForceMind/ChatGPT/actions/runs/52896921693)通过 ARM 与 x86 构建检查，未运行 Gecko 网页验收。[Android 15 模拟器](https://github.com/ForceMind/ChatGPT/actions/runs/52896917282)手机、平板各通过 23 项工作台测试，涵盖合成 ZIP、暂停后重开、工作区及账号隔离、重复导入、附件、搜索定位分支和返回列表。[测试包](https://github.com/ForceMind/ChatGPT/actions/runs/52896914249/artifacts/18301629233)含独立 Debug 包，不用于覆盖正式版。设备测试通过合成数据直接调用导入模块，系统文件选择器和真实个人导出包仍需真机核对。
6. 第一批候选代码与合成回归已完成。三端均未使用真实聊天记录。沿用官方导出、本地加密、账号隔离和只读副本。各端独立使用，切换账号不沿用已选文件，不采集网页。正式发布、官网和更新清单仍使用现有版本。

网页恢复快照保留原有生命周期，不作为完整历史。各设备继续独立运行。会话库研究与本次三端资产中心同步分开进行。
