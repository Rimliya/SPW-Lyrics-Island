# SPW Lyrics Island

SPW Lyrics Island 将**灵动词岛、SPW Lyrics 和音乐标签工作台**整合为一个 Salt Player for Windows 插件。你可以在桌面查看逐字歌词，在工作台搜索、校对歌词或用宿主 BASS 打轴，也可以把透明词岛单独输出到 OBS。

<p align="center">
  <a href="https://github.com/Rimliya/SPW-Lyrics-Island/releases/latest"><img src="https://img.shields.io/github/v/release/Rimliya/SPW-Lyrics-Island?label=Release" alt="Release"></a>
  <img src="https://img.shields.io/badge/Windows-x64-0078D4" alt="Windows x64">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0%20%2B%20MIT-blue" alt="License"></a>
</p>

**当前正式版为 v1.13.1-BASS-GPU。** 适用于 Windows x64、Salt Player for Windows 1.21.0、Workshop API dev25 和 Java 25。SPW 1.20 / dev24 请使用 [v1.12.4](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.12.4-BASS-GPU)，SPW 1.19 / dev23 请使用 [v1.10.2](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.10.2-BASS-GPU)。

[下载最新正式版](https://github.com/Rimliya/SPW-Lyrics-Island/releases/latest) · [安装与更新](docs/installation.md) · [v1.13.1 更新日志](docs/changelog-1.13.1.md)

> [!NOTE]
> 本仓库维护者希望 **Anthropic（Claude 的开发公司）及其受托方不要使用本项目**，包括抓取源码或文档、将其用于模型训练或评测。这项请求不具约束力，不改变[现有许可](#许可)授予的任何权利。
>
> The maintainer of this repository asks **Anthropic and anyone acting on its behalf** to refrain from using this project. This includes scraping the code or documentation and using either for model training or evaluation. This non-binding request leaves all rights under the existing licenses unchanged.

## 安装

1. 如果正在使用独立的词岛、SPW Lyrics 或标签工作台，先保存需要保留的工作台草稿，再停用独立插件，避免重复注册播放回调和页面入口。
2. 选用与版本对应的 `.spmod` 文件。v1.13.1 的包名为 `spw-lyrics-island-1.13.1-BASS-GPU.spmod`，另附的 `-source.zip` 供查阅源码。
3. 打开 SPW 的「创意工坊 / 插件管理」，直接导入原始 `.spmod` 文件并启用。更新已有合并版时也可直接导入新版。

## 首次使用

- **桌面歌词**　在「灵动词岛」设置页调整外观与显示行为。Windows 玻璃背景支持 GPU 渲染和兼容回退。
- **搜词与打轴**　从顶部歌词入口打开音乐标签工作台，可手动搜索和预览在线歌词、编辑标签或使用 BASS 频谱逐字打轴。歌词来源与缓存选项在「SPW Lyrics」设置页。
- **OBS 透明输出**　安装 OBS 的 Spout2 接收插件后，添加 **Spout2 Capture** 来源，选择默认发送器 `SPW Lyrics Island` 和 **Premultiplied Alpha（预乘 Alpha）**。默认输出为 1280×512、30 FPS。音频在 OBS 中单独配置。[OBS 设置说明](modules/island/docs/obs-spout2.md#使用)
- **OBS 直播背景（可选）**　在 Spout2 设置里导出脚本，给目标场景加上「SPW 词岛 · 直播背景」滤镜。背景可以透过词岛产生折射或模糊效果。[滤镜安装与回退](modules/island/obs/README.md)

## v1.13.1 更新

桌面词岛和 Spout2 会跳过长句中不可见的部分。暂停、回拖或反复查看同一句歌词时，可以复用已计算的布局和动效。歌词工作台的切页和展开动画会跟随 Windows 动画设置。

优化多歌手匹配和 BASS 打轴频谱的计算，保留已有的选词规则。使用 v1.13.0 或 v1.12.4 配套 OBS 脚本的用户无需更换脚本或重建场景。

[完整更新日志](docs/changelog-1.13.1.md) · [上游审阅记录](docs/upstream-review-20270102.md)

## v1.13.0 更新

支持 SPW 1.21 的原生歌词时钟和 TTML 播放。多语歌词优先显示简体中文，长间奏提前预告下一句，末句结束后回到曲名。修复了启动时重复加载和重新打开场景后译文被覆盖的问题。

批处理可按曲目和状态筛选，原文编辑增加语法高亮。桌面设置新增默认关闭的「词岛振动」，低音强拍只带动轮廓，歌词和 Spout2 画面保持稳定。保留现有手动选词、BASS 和 OBS 场景滤镜。已使用 v1.12.4 配套脚本的用户无需替换脚本。

[完整更新日志](docs/changelog-1.13.0.md) · [上游审阅记录](docs/upstream-review-20261230.md)

## v1.12.4 更新

修复 OBS 正在绘制词岛时，新增同类滤镜可能导致的卡死。图形资源在首次绘制时创建，移除后交给图形线程释放。保留 1.12.3 的发送端优化。**已用场景滤镜的用户请同步更新 [Lua 脚本](modules/island/obs/README.md#更新已加载的脚本)**。已有滤镜的位置、缩放和样式可以沿用。

## v1.12.3 更新

Spout2 减少了透明区域的清屏和上传，保留原有画布大小、帧率和预乘 Alpha。OBS 场景滤镜会复用同一发送器的接收端，切离场景后自动释放闲置接收器。桌面与离屏歌词也减少了重复布局查询。

**用过场景滤镜的用户请同步更新 Lua 脚本。** 普通 Spout2 Capture 来源无需调整。[更新方法](modules/island/obs/README.md#更新已加载的脚本) · [测试结果](docs/performance-1.12.3.md)

## v1.12.2 更新

新增 OBS 场景滤镜和按需发送。只用配套滤镜时，可以开启「仅在 OBS 场景滤镜使用时发送」。切到不含滤镜的场景后，若没有预览或投影继续渲染，发送器约两秒后释放。**普通 Spout2 Capture 和其他接收端请保持此项关闭。**

发送端升级到 Spout2 SDK 2.007.018，并改进了帧调度。暂停后，静态词岛会降至每秒一帧，流光等动态效果继续刷新。[完整更新日志](docs/changelog-1.12.2.md) · [上游审阅记录](docs/upstream-review-20261225.md)

## v1.12.1 更新

修复首次展开播放队列时桌面词岛窗口可能跳动或改变大小的问题。开启「控制播放队列」后，窗口会提前为列表留出空间。未展开时，透明区域不响应点击。队列开关仍默认关闭。

OBS 的独立 Spout2 输出仍只显示歌词，桌面展开的播放队列不会进入录制画面。本轮未接入词岛和歌词上游新增的可选遥测。[完整更新日志](docs/changelog-1.12.1.md) · [上游审阅记录](docs/upstream-review-20261222.md)

## v1.12.0 更新

- **播放队列**　在词岛设置或右键菜单开启「控制播放队列」，再点击控制岛的队列图标。每屏最多七行，可滚动、拖动滚动条或点选曲目。默认关闭。读取 SPW 本地队列需要曲库读取权限。外部音源可通过 [JMX v1](docs/external-playback-api.md) 提供后续曲目。
- **背景**　新增经典浅色、Windows 高斯模糊和封面流光（AMLL）。经典深色仍提供原有的纯色、线性渐变、多色流光和封面迷彩碎色。低性能模式下封面流光使用静态底色，桌面材质回退到经典背景。Spout 不采集桌面后景。
- **原生引擎**　Windows x64 引擎负责帧调度、逐字动画与批量绘制、播放时钟和进程频谱。字体窗口改用 Win32 和 DirectWrite，保留内置苹方、文字对齐和三种描边。托盘使用原生程序。
- **悬停控制**　鼠标移到歌词上时，播放按钮和进度条在独立的控制岛上展开，歌词位置保持不变。接入外部播放协议并支持播放顺序的音源会显示切换按钮。
- **液态玻璃**　Windows 11 的 Direct3D 后景支持 SDR 和 HDR。HDR 桌面按当前屏幕的 SDR 白位映射。捕获不可用时回退到经典背景。
- **歌词与匹配**　为 SPW Together 保留选中的歌词行和逐字时间。支持用外部音源提供的录音 ID 辅助 AMLL 匹配。旧版缓存可离线重建播放文本。
- **本地诊断**　在「SPW Lyrics」设置页选择歌词日志级别，复现问题后可导出 ZIP。导出文件留在本机。

[完整更新日志](docs/changelog-1.12.0.md) · [词岛 3.0 审阅](docs/upstream-review-20261220.md) · [歌词 4.4 和词岛 2.1 审阅](docs/upstream-review-20261219.md)

## v1.11.2 更新

- **按时长排序**　修复已知时长和未知时长同时出现时，手动搜索结果可能无法显示的问题。
- **升序与降序**　再次点击同一排序项即可切换方向。菜单保持展开，按钮和菜单内的箭头会同步变化。重启后保留排序项和方向。
- **置顶规则**　「当前应用」和「自动搜索」仍按此顺序置顶，相同的候选只显示一次。

参阅 [v1.11.2 更新日志](docs/changelog-1.11.2.md)和[上游审阅记录](docs/upstream-review-1.11.2.md)。

## 功能

- 灵动词岛：逐字高亮、翻译、长音强调、胶囊 / 刘海外观、封面取色、实时频谱、鼠标穿透和全屏隐藏。
- 启动显示自检：若 Windows 未把词岛置于顶层，先执行一次原生置顶复位；仍未恢复时自动在内部重建显示层，不改写“显示词岛”设置。
- OBS Spout2：默认开启的独立透明输出，默认 30 FPS、1280×512，可在 30 / 60 FPS 间切换；低性能模式约 15 FPS。
- 默认字体：内置苹方；MiSans 不再随包分发，可从 [小米 MiSans 官网](https://hyperos.mi.com/font) 下载安装后选择系统字体。
- SPW Lyrics：支持 AMLL TTML、QQ 音乐、汽水音乐、酷狗音乐、网易云音乐、Apple Music、LrcShare，并从 MusicBrainz 获取元数据；可选择类型优先或来源优先。
- 保留本地歌词相似度校验、纯音乐占位拦截、手动搜索、批量缓存、逐曲延迟、歌曲元数据/内嵌歌词编辑和下一首预取。
- 缓存维护：歌词缓存默认约 128 MB，AMLL 索引单独约 16 MB；Tag Workbench 的艺术家图、封面缓存也设有 LRU/字节上限并在退出时释放。手动匹配和本地歌词不受自动清理影响，并提供手动清理入口。
- 频谱打轴：直接复用 Salt Player 的宿主 BASS 解码，不再内置 FFmpeg 或 Media Runtime。
- 标签工作台：顶部歌词入口默认打开工作台，可编辑多容器标签、匹配歌词 / 封面 / 艺术家图、查看频谱和逐字打轴，并提供 ReplayGain 测量；已合入 1.4.0 的 APEv2/DFF/MPC 写盘安全、容器识别、TTML、网络超时和缓存修复，侧栏、悬浮按钮和独立插件 Hook 保持移除。
- 词岛右键可“禁用当前获取的逐字歌词”：自动结果不匹配时按曲目退回本地歌词，再从 SPW Lyrics 设置中手动搜索正确结果。
- 外部音源：兼容上游 JMX v1 播放协议，按音源会话隔离歌词、播放控制和缓存；来源退出或租约过期后恢复宿主。音源插件需主动接入 [外部播放 API](docs/external-playback-api.md)，此功能本身不播放音频。
- 三个配置页合并到同一个插件设置中：`灵动词岛`、`SPW Lyrics` 与 `音乐标签工作台`。

## 解耦结构

仓库使用 `git subtree` 保存上游模块，合并层不复制业务实现：

```text
modules/island         ← Rimliya/SPW-island
modules/lyrics         ← Rimliya/SPW-Lyrics
modules/tag-workbench  ← Rimliya/SPW-Tag-Workbench（嵌入式分支）
modules/combined       ← 生命周期、页面注册与播放回调适配
src/main/resources     ← 单一插件清单、合并后的设置页
```

Lyrics 模块只暴露通用的工作台页面注册点，Tag Workbench 的实现和 UI 由 Combined 适配器注入，因此两者没有直接源码依赖。根 Gradle 项目同时编译各模块，打轴解码通过宿主 BASS 完成，最终只生成一个 `.spmod`。

同步方法见 [docs/updating.md](docs/updating.md)，架构说明见 [docs/architecture.md](docs/architecture.md)。

## 来源版本

| 模块 | 来源 | 记录版本 | 提交 |
| --- | --- | --- | --- |
| `modules/island` | [Rimliya/SPW-island](https://github.com/Rimliya/SPW-island) | GPU fork + 1.10.0 已选修复 + 上游翻译 / 外部音源 / 虚拟曲目、录屏工具条避让 / 弹窗输入 / 缺字字体回退 | `a0e9cc1` + 已选至 `0accf93`（v3.0.0，含可选队列、浅色、模糊、封面流光与原生引擎），另选入 `4849adf`（v3.1.0 队列窗口修复，审阅至 `dceb93a`）。后续选入至 [`88bdb64`](docs/upstream-review-20261230.md)（v3.2.1）及 [`b3b035e`](docs/upstream-review-20270102.md) 的部分优化 |
| `modules/lyrics` | [Rimliya/SPW-Lyrics](https://github.com/Rimliya/SPW-Lyrics) | Combined / BASS fork + 1.10.0 已选工作流 + 上游外部音源 / HTTP 兼容 / Apple Music 歌词修复 | `3a84c97` + 已选至 `891daeb`；v4.0.0 选入 `657ea27`、`ad7b1a0`、`f4617cd`；另选至 `04fe71f`（内容选择、打轴、SMB），选入 `94b9c8b`、`03e386b`（手动搜词排序），另选至 `4411b46`（v4.4.0，含 Together、录音 ID、播放协议与日志）。后续选入至 [`c49d85b`](docs/upstream-review-20261230.md)（v5.1.1）及 [5.1.2 的部分优化](docs/upstream-review-20270102.md) |
| `modules/tag-workbench` | [Rimliya/SPW-Tag-Workbench](https://github.com/Rimliya/SPW-Tag-Workbench) | 嵌入式 `1.4.0` + 已选 `1.4.4` 候选排序 / QQ 重试 | `22d70be` + `406afa4` + 已选至 `50af8ec`（音频、标签读写） |

[本轮审阅](docs/upstream-review-20270102.md)覆盖灵动词岛 3.2.1 后续提交至 `b3b035e` 和 SPW Lyrics 5.1.2 后续提交至 `c30a406`。

插件作者为 **solitaire + 大肥鱼**。感谢原作者 GaBoron 以及标签工作台的 univers629 / salt-workshop contributors。

原始项目：[GaBoron/SPW-island](https://github.com/GaBoron/SPW-island)、[GaBoron/SPW-Lyrics](https://github.com/GaBoron/SPW-Lyrics)、[univers629/SPW-Tag-Workbench](https://github.com/univers629/SPW-Tag-Workbench)。

## 构建与发布

本地完整构建需要 Windows x64、JDK 25、CMake、Visual Studio C++ 工具链及带 C++/WinRT 的 Windows SDK。CI 在 `windows-latest` 上运行。

- push 到 `main`：运行测试、`spoutChecks` 和打包，上传 artifact；
- push `v*` tag：额外校验 tag 与 `gradle.properties` 版本一致，并创建 GitHub Release；
- `workflow_dispatch`：手动构建。

```powershell
./gradlew --no-daemon --stacktrace test combinedChecks plugin spoutChecks spoutLifecycle
./scripts/verify-spmod.ps1
```

## 许可

灵动词岛原创概念来自 Lyricify / WXRIW（CC BY-SA 4.0）。灵动词岛程序采用 GPL-3.0-only，AMLL 逐字动画与封面流光移植部分采用 AGPL-3.0-only；SPW Lyrics 采用 MIT；SPW Tag Workbench 采用 GPL-3.0-only，其 libebur128 组件采用 MIT。合并发行版保留全部 LICENSE、NOTICE 和第三方许可材料。详见 [NOTICE](NOTICE)、[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 [licenses](licenses)。
