# SPW Lyrics Island

SPW Lyrics Island 将**灵动词岛、SPW Lyrics 和音乐标签工作台**整合为一个 Salt Player for Windows 插件。你可以在桌面查看逐字歌词，在工作台搜索、校对歌词或用宿主 BASS 打轴，也可以把透明词岛单独输出到 OBS。

<p align="center">
  <a href="https://github.com/Rimliya/SPW-Lyrics-Island/releases/latest"><img src="https://img.shields.io/github/v/release/Rimliya/SPW-Lyrics-Island?label=Release" alt="Release"></a>
  <img src="https://img.shields.io/badge/Windows-x64-0078D4" alt="Windows x64">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0%20%2B%20MIT-blue" alt="License"></a>
</p>

**本分支为 1.11.0-test.4-BASS-GPU 测试版，要求 Windows x64、SPW 1.20.0、Workshop API dev24 和 Java 25。** 支持按类型筛选歌词、单曲选择正文 / 翻译 / 音译、重新分词和文本格式化。详见[上游审阅和测试说明](docs/upstream-review-20261216.md)。

test.4 修复了暂停时写回同一文件后频谱消失的问题。只有行时间的歌词在分词时会按词数均分时间，写入前请按实际演唱校准。已有逐字时间按原有边界处理。多声部或旧稿重叠过密时，频谱仅显示选中词的文字，其他词块仍可拖动。

**当前正式版为 v1.10.2-BASS-GPU。** 运行环境为 Windows x64、Salt Player for Windows 1.19.0 或更高版本、Workshop API dev23 和 Java 25。

[下载正式版](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.10.2-BASS-GPU) · [安装与更新](docs/installation.md) · [完整更新日志](docs/changelog-1.10.2.md)

## 安装

1. 如果正在使用独立的词岛、SPW Lyrics 或标签工作台，先保存需要保留的工作台草稿，再停用独立插件，避免重复注册播放回调和页面入口。
2. 从正式版附件下载 `spw-lyrics-island-1.10.2-BASS-GPU.spmod`。另附的 `-source.zip` 供查阅源码。
3. 打开 SPW 的「创意工坊 / 插件管理」，直接导入原始 `.spmod` 文件并启用。更新已有合并版时也可直接导入新版。

## 首次使用

- **桌面歌词**　在「灵动词岛」设置页调整外观与显示行为。Windows 玻璃背景支持 GPU 渲染和兼容回退。
- **搜词与打轴**　从顶部歌词入口打开音乐标签工作台，可手动搜索和预览在线歌词、编辑标签或使用 BASS 频谱逐字打轴。歌词来源与缓存选项在「SPW Lyrics」设置页。
- **OBS 透明输出**　安装 OBS 的 Spout2 接收插件后，添加 **Spout2 Capture** 来源，选择默认发送器 `SPW Lyrics Island` 和 **Premultiplied Alpha（预乘 Alpha）**。默认输出为 1280×512、30 FPS。音频在 OBS 中单独配置。[OBS 设置说明](modules/island/docs/obs-spout2.md#使用)

## v1.10.2 更新

暂停时重载歌词，歌词时钟会保持暂停。更改关键词或歌词来源时会取消旧搜索，连续切换候选时只保留当前预览。Windows 玻璃背景捕获到新帧时会唤醒渲染器。Spout2 软件兼容模式按需分配并复用像素缓冲，关闭输出时释放离屏资源。发行包也按实际组件补齐了第三方声明。

上一版的缓存校验、画布回收、录屏工具条避让和字体回退等调整见 [v1.10.1 更新日志](docs/changelog-1.10.1.md) 与[优化记录](docs/optimization-124.md)。外部音源、虚拟曲目恢复等上游移植记录见 [v1.10.0 审阅记录](docs/upstream-review-20261110.md)。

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
| `modules/island` | [Rimliya/SPW-island](https://github.com/Rimliya/SPW-island) | GPU fork + 1.10.0 已选修复 + 上游翻译 / 外部音源 / 虚拟曲目；录屏工具条避让 / 弹窗输入 / 缺字字体回退 | `a0e9cc1` + 已选至 `2d0910f`（歌词索引、悬停、频谱、玻璃） |
| `modules/lyrics` | [Rimliya/SPW-Lyrics](https://github.com/Rimliya/SPW-Lyrics) | Combined / BASS fork + 1.10.0 已选工作流 + 上游外部音源 / HTTP 兼容 / Apple Music 歌词修复 | `3a84c97` + 已选至 `891daeb`；v4.0.0 选入 `657ea27`、`ad7b1a0`、`f4617cd`；另选至 `04fe71f`（内容选择、打轴、SMB） |
| `modules/tag-workbench` | [Rimliya/SPW-Tag-Workbench](https://github.com/Rimliya/SPW-Tag-Workbench) | 嵌入式 `1.4.0` + 已选 `1.4.4` 候选排序 / QQ 重试 | `22d70be` + `406afa4` + 已选至 `50af8ec`（音频、标签读写） |

插件作者为 **solitaire + 大肥鱼**。感谢原作者 GaBoron 以及标签工作台的 univers629 / salt-workshop contributors。

原始项目：[GaBoron/SPW-island](https://github.com/GaBoron/SPW-island)、[GaBoron/SPW-Lyrics](https://github.com/GaBoron/SPW-Lyrics)、[univers629/SPW-Tag-Workbench](https://github.com/univers629/SPW-Tag-Workbench)。

## 构建与发布

本地完整构建需要 Windows、JDK 25、CMake、Visual Studio C++ 工具链和 .NET Framework 编译器。CI 使用 `windows-latest`：

- push 到 `main`：运行测试、`spoutChecks` 和打包，上传 artifact；
- push `v*` tag：额外校验 tag 与 `gradle.properties` 版本一致，并创建 GitHub Release；
- `workflow_dispatch`：手动构建。

```powershell
./gradlew --no-daemon --stacktrace test combinedChecks plugin spoutChecks
./scripts/verify-spmod.ps1
```

## 许可

灵动词岛原创概念来自 Lyricify / WXRIW（CC BY-SA 4.0）。灵动词岛程序采用 GPL-3.0-only，AMLL 动画移植部分采用 AGPL-3.0-only；SPW Lyrics 采用 MIT；SPW Tag Workbench 采用 GPL-3.0-only，其 libebur128 组件采用 MIT。合并发行版保留全部 LICENSE、NOTICE 和第三方许可材料。详见 [NOTICE](NOTICE)、[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 [licenses](licenses)。
