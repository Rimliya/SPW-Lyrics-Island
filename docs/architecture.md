# 架构与模块边界

## 目录

| 目录 | 职责 |
| --- | --- |
| `modules/island` | 灵动词岛定制模块，包含窗口、绘制、Spout2、原生组件与设置 |
| `modules/lyrics` | SPW Lyrics 定制模块，包含来源搜索、匹配、缓存、手动搜索和批量处理 |
| `modules/tag-workbench` | SPW Tag Workbench 嵌入式分支，包含标签、封面、艺术家图、频谱、打轴与 ReplayGain |
| `modules/combined` | 合并生命周期、通用页面适配、播放状态桥接与单一播放 Extension |
| `src/main/resources` | 单一插件清单、源码链接和构建时生成的合并设置页 |
| `scripts` | 上游同步与 `.spmod` 校验 |
| `.github/workflows` | Windows 构建、artifact 和 tag 发布 |

合并相关的转发放在 `modules/combined`。业务修改留在所属模块。同步 fork 时，先对照[上游审阅记录](upstream-review-20261230.md)，保留合并版已移植的补丁。Tag Workbench 的嵌入式生命周期只保留在 `EmbeddedWorkbench.kt`，其独立 `MainPlugin`、侧栏和 AppNavigation Hook 在 Combined 构建中排除。

## 生命周期

`SPWLyricsIslandPlugin` 继承词岛的 `IslandPlugin`：

1. 启动词岛运行时；
2. 启动 Tag Workbench 的嵌入式运行时，不注册独立插件或宿主 Hook；
3. 启动 Tag 播放桥并回放启动期间收到的最新宿主状态；
4. 向 Lyrics 的通用页面注册点注入工作台 UI；
5. 安装 `PluginRuntime`（SPW Lyrics）；
6. 任一步失败时按逆序回滚已启动的部分；
7. 停止时先解除页面注册，再关闭歌词、Tag Workbench 和词岛运行时。

## 播放回调

宿主只看到一个 `SPWLyricsIslandPlaybackExtension`。它把回调同时转发给：

- `IslandPlaybackExtension`：播放时间线、歌词行和状态；
- `SpwLyricsExtension`：本地歌词缺失检查与歌词替换；
- Tag Workbench 的 `Repo`：经 `TagPlaybackBridge` 转发曲目、播放状态、位置与歌词行；工作台尚未启动时只缓存最新状态，就绪后一次性回放。

这样既不依赖宿主对多个 Extension 的加载顺序，也不需要把各模块的业务代码交叉引用。

## 资源合并

构建任务读取：

```text
modules/island/src/main/resources/preference_config.json
modules/lyrics/src/main/resources/preference_config.json
modules/tag-workbench/src/main/resources/preference_config.json
```

然后把三个 `configs` 数组拼成一个 `preference_config.json`。各模块自己的 `META-INF/extensions.idx`、`project.properties` 和独立插件清单不参与根包，根项目提供唯一版本。Tag Workbench 的 i18n、`ebur128.dll`、GPL 文本和 libebur128 许可由根 `processResources` 合并。

## 依赖

打轴频谱直接复用 SPW 宿主已经初始化的 BASS：插件只创建短期 decode stream，不初始化、不关闭宿主引擎，也不打包 FFmpeg/Media Runtime。最终只打一个 `.spmod`。Kotlin、Workshop API、JNA 和 PF4J 仍由 SPW 宿主提供，不随包重复分发。

## 占用与回调优化

- 根项目只打包一套 Compose、Skiko、JNA、Jaudiotagger 和字体资源，各模块不会各自携带副本。
- Lyrics 只暴露 `LyricsWorkspacePageProvider` 通用注册点；Combined 注入 Tag Workbench UI，Lyrics 不直接引用 Tag Workbench 类。
- Tag Workbench 不再安装侧栏、FAB、AppNavigation 替换或第二个播放 Extension。
- 词岛启动后使用原生窗口诊断做一次显示自检；x64 置顶请求使用完整 64 位 HWND 常量并校验实际 `WS_EX_TOPMOST`/可见状态，必要时再内部重建显示层，不写回用户设置。
- `lib/kotlin-stdlib-*.jar` 由 SPW 宿主提供，打包时明确排除。
- 手动搜索和批量处理窗口在第一次打开时才加载 Compose/Skiko；不用这些窗口时不会初始化额外渲染上下文。
- 宿主只注册一个播放 Extension。词岛继续接收全部播放事件；Tag Workbench 通过可回放的状态桥接收最新快照；Lyrics 只在歌词加载链路中参与。
- Windows 桌面词岛独立设置 Skia 图层的资源缓存上限为 32 MiB，已有更低预算时沿用原值。只复制当前图层的属性，不修改播放器或其他窗口。该上限不包含交换链、渲染目标和驱动分配。
- 词岛在 EDT 上生成不可变 `IslandGpuFrame` 并通过 `AtomicReference` 发布；GPU 渲染线程和 Spout 发送线程不再读取 Swing 面板或可变频谱数组。
- Lyrics 的在线工作拆为播放/手动 4、预取 2、批量 2 三个 Provider 池，批量任务不会占满当前播放请求。
- SPW 1.21 使用原生歌词时钟和 TTML。多个本地来源交给宿主按设置排序，明确保存的手动选择优先。外部音源沿用独立的 SPL 和 JMX 输出，按会话隔离重试。
- 歌词缓存默认约 128 MB，AMLL 索引约 16 MB；空闲维护按最近使用时间清理，当前曲目、手动匹配和本地歌词受保护。
- AMLL 首次索引构建和刷新都在后台执行，使用完整 `raw-lyrics-index.jsonl`，同时读取旧 `index.jsonl` 作为升级回退；自动匹配在原有请求时限内读取不可变快照，并在首次就绪或刷新完成后复查新版本。
- Tag Workbench v1.4.0 的艺术家图/封面缓存设 LRU 与字节上限，退出时释放；APEv2、DFF、Ogg、RIFF 等格式使用有界流式读取或安全写盘路径。
- `combinedChecks` 在不启动 SPW 的情况下验证合并设置、Extension 注册、各回调代理、Tag Workbench 资源与页面注册；`verify-spmod.ps1` 再检查重复库名和 Kotlin 标准库泄漏。

## v1.11.1 跨模块写入和后台任务

- `modules/combined/.../audio` 提供两个编辑器共用的文件事务和容器文本同步代码。根项目只编译一份，歌词与标签工作台的独立构建从同一源码目录引用。两个入口按真实路径排队，在提交前核对文件版本。检测到多重硬链接时拒绝原子替换。
- 文件写入使用同卷暂存、强制落盘和原子替换。歌词入口另留一份用于写后校验的恢复副本。校验失败时先检查目标是否仍是刚写入的版本，无法安全回退时保留副本路径。工作台在暂存件上校验，保存完成只确认与快照一致的草稿内容。
- 写入成功会通知本地歌词与封面缓存。缓存实例保有自己的回调，共享协调器只保存弱引用。读取和解析在歌曲选择锁之外执行，发布前复核请求及选择版本。
- 手动搜词采用共同的搜索和首轮检查时限。先发布候选，再检查各来源的前两条，其余按可见范围、筛选和预览需求加载。同一候选的并发请求共享结果。
- 打轴解码先低通再重采样。频谱复用窗函数与 FFT 旋转因子，并让 128 个频带连续覆盖正频率。Spout2 按配置和渲染路径分开计数，窗口以实际发送成功数计算 FPS，分别记录准备、排队、绘制、上传与端到端 P95。
- SPW 和插件各有一套 Skiko。Windows 进程的 `skiko.library.path` 为全局属性，宿主与插件的 DLL 存在接口差异。先通过父类加载器等待宿主 `Library.load()` 完成，再限于插件首次加载时临时指定插件目录。重复调用复用已加载的库，失败时恢复属性并允许重试。如果使用宿主共享的 Library 类，直接沿用宿主加载逻辑。
