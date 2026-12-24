# 第三方许可与署名

## Spout2（本地 OBS 输出扩展）

Windows 发送器静态链接 [leadedge/Spout2 2.007.018](https://github.com/leadedge/Spout2/tree/2.007.018) 的 DirectX 11 必需源码。
作者 Lynn Jarvis 及各源文件列出的贡献者，采用 BSD-2-Clause；原文见
`licenses/Spout2-BSD-2-Clause.txt`，源码位置为 `modules/island/native/spout/vendor/`。
本项目原生桥采用 GPL-3.0-only。

## 灵动词岛

“灵动词岛 / Dynamic Lyrics Island”原创为 **Lyricify / WXRIW（XY Wang）**，首次创作于 2022-09-30。
[原始声明](https://github.com/WXRIW/Lyricify-App#lyricify-原创)将这项创作以 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) 许可。

本项目是面向 SPW 的独立改编：重新实现播放接入、文字塑形与绘制、逐字高亮、窗口伸缩、播放控制、设置和 Windows 悬浮窗口行为。视觉和交互改编继续采用 CC BY-SA 4.0；保留署名、原始来源、许可链接和改动说明，不暗示原作者认可或参与本项目。没有复制或分发 Lyricify 应用程序、标志、截图或未公开源码。

新增程序代码采用 [GPL-3.0-only](LICENSE)。Creative Commons 将 GPLv3 列为 [CC BY-SA 4.0 的单向兼容许可](https://creativecommons.org/compatible-licenses/)，因此代码贡献采用 GPLv3 不会替换原始创作的 CC BY-SA 许可。视觉设计及本文等文档按 CC BY-SA 4.0 提供。完整文本见 [CC-BY-SA-4.0.txt](licenses/CC-BY-SA-4.0.txt)。

## AMLL 歌词动画与封面流光

[Apple Music-like Lyrics](https://github.com/amll-dev/applemusic-like-lyrics)，AMLL contributors（包括 Steve-xmh），采用 [AGPL-3.0](licenses/AGPL-3.0.txt)。参考版本为 `58ccd3ffae7ec4e9a6d1cdb0dd88ac8c767f68a8`。

2026-09-04 将其 `packages/core/src/lyric-player/dom/lyric-line.ts` 中的逐字抬升、长音强调曲线、持续时间缩放和末词增强移植到 `AmllMotion.kt`，改用 Kotlin 按播放时间采样，并接入 Java2D 字形绘制与单行换行动画。未嵌入 AMLL 的 DOM、WebGL 或第三方弹簧实现。

2026-12-19，GaBoron 将上述曲线适配到 `native/engine/AmllMotion.cpp`，用于批量计算字形簇的位移、缩放和发光。合并版在 2026-12-20 引入此实现，兼容绘制仍使用 Kotlin 版本。

`IslandArtworkFlow.kt` 改编自 GaBoron 的 [AMLL into SPW](https://github.com/GaBoron/AMLL-into-SPW/tree/e56035ab24482d08cc4d30c2dc251724c1f858ca/src/main/kotlin/io/github/gaboron/amllspw) 中的 `ui/ArtworkFlowRenderer.kt` 和 `cover/BlurredCoverArtwork.kt`，将普通流光的封面预处理、多层旋转和切歌过渡适配到词岛轮廓和播放进度。噪声和暗角来自 SteveXMH 及 AMLL 贡献者的 [Mesh 片段着色器](https://github.com/amll-dev/applemusic-like-lyrics/blob/832bad5f16ec2a7f96d06707ef927c9a4d3713d3/packages/core/src/bg-render/mesh-renderer/mesh.frag.glsl)。

`AmllMotion.kt`、`native/engine/AmllMotion.cpp` 和 `IslandArtworkFlow.kt` 保持 **AGPL-3.0-only**，其他原有程序文件保留 **GPL-3.0-only**。依据 GPLv3 与 AGPLv3 的第 13 条组合分发，同时保留两份许可和完整对应源码；这不改变 Lyricify 原创的 CC BY-SA 4.0 许可。详见 [NOTICE](NOTICE) 中的来源、改动日期及组合说明。

## SPW Tag Workbench

“音乐标签工作台 / SPW Tag Workbench”来源于
[salt-workshop / SPW-Tag-Workbench](https://github.com/univers629/SPW-Tag-Workbench)，
Copyright (C) 2026 salt-workshop contributors，采用 **GPL-3.0-only**。本项目从
[Rimliya/SPW-Tag-Workbench](https://github.com/Rimliya/SPW-Tag-Workbench) 的
`feat/embedded-workbench` 分支嵌入 `modules/tag-workbench`。

为适配 Combined 发行版，移除了独立插件 ID、侧栏、悬浮按钮、AppNavigation
替换和独立 Extension 注册；保留标签读写、封面 / 艺术家图、歌词、频谱、打轴、
批量匹配与 ReplayGain 能力，由 Combined 统一初始化、转发播放状态并注册页面。
原项目的完整 GPL 许可与第三方声明随包保存在 `classes/licenses/tag-workbench/`。

其中的 [libebur128](https://github.com/jiixyj/libebur128) 1.2.6 由 Jan Kokemüller
以 MIT 许可发布，用于 ReplayGain / EBU R128 响度测量。其许可原文随包保存为
`classes/licenses/tag-workbench/libebur128-COPYING.txt`，对应源码位于
`modules/tag-workbench/native/`。

## 依赖与构建工具

[AndroidLiquidGlass / Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)，Copyright 2025 Kyant，采用 [Apache-2.0（原文）](licenses/AndroidLiquidGlass-LICENSE.txt)。参考提交 `65ab177e90e5c1d8c62e70cf7755841982da65f6`；2026-10-15 将 `internal/Shaders.kt` 的 Lens、七采样色散与 Default Highlight 移植到 `IslandGlassShaders.kt`，并在 Skia 中复现 `ColorFilter.kt`、`HighlightModifier.kt` 的 Vibrancy、滤镜顺序及独立 PLUS 高光合成。使用真实 Windows 桌面裁片；轮廓距离与法线适配原有动态 Path，限制色散并减弱背光侧，未引入 Compose 组件。原始声明与改动见 [NOTICE](NOTICE)。

| 项目 | 使用范围 | 许可与保留材料 |
| --- | --- | --- |
| [SPW Workshop API](https://github.com/Moriafly/spw-workshop-api)，Moriafly | 编译使用 0.1.0-dev24；由 SPW 提供，不装入插件 | Apache-2.0；[完整文本](licenses/Apache-2.0.txt)，署名见 [NOTICE](NOTICE) |
| [SPW API example](https://github.com/Moriafly/spw-workshop-api/tree/0.1.0-dev20/example) | 改编 Gradle 插件 ZIP 布局与清单配置 | [Apache-2.0（原文）](licenses/SPW-Workshop-Example-LICENSE.txt)，改动见 NOTICE |
| [JNA / JNA Platform](https://github.com/java-native-access/jna/tree/5.18.1)，JNA contributors | 随包提供 5.18.1；鼠标穿透、全屏判断与原生输入区域 | JNA 双许可中选择 Apache-2.0；保留 [JNA LICENSE](licenses/JNA-LICENSE.txt)、[第三方声明](licenses/JNA-THIRD-PARTY.txt)、[libffi 许可](licenses/JNA-libffi-LICENSE.txt) 与 JAR 内原始许可 |
| [Gson](https://github.com/google/gson/tree/gson-parent-2.11.0)，Google | 随包提供 2.11.0；配置 JSON 的读取与序列化 | Apache-2.0；保留 JAR 内声明及 [完整文本](licenses/Apache-2.0.txt) |
| [Jaudiotagger](https://www.jthink.net/jaudiotagger/)，Paul Taylor 与 contributors | 随包提供未修改的 3.0.1，用于音频标签读写、时长与内嵌封面；独立 JAR 可替换 | LGPL-2.1-or-later；附带 [许可全文](licenses/LGPL-2.1.txt) 。对应版本的[源码 JAR](https://repo.maven.apache.org/maven2/net/jthink/jaudiotagger/3.0.1/jaudiotagger-3.0.1-sources.jar)可单独下载 |
| [MiSans](https://hyperos.mi.com/font)，Xiaomi | 不单独分发 MiSans 字体；内置苹方风格字体使用 MiSans VF 作为底包字形来源 | MiSans 字体许可；[许可文件](licenses/MiSans-License.pdf) |
| 内置苹方风格字体，fork 维护者提供 | Windows 默认歌词字体；字体文件由用户提供并随包分发 | 来源与使用说明见 [PingFang-NOTICE.txt](licenses/PingFang-NOTICE.txt) |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform)，JetBrains / Android Open Source Project | 编译使用 Compose Desktop 1.13.0-rc01，运行时由宿主提供 | Apache-2.0；保留 JAR 内声明与 [完整文本](licenses/Apache-2.0.txt) |
| [Skiko](https://github.com/JetBrains/skiko/tree/v0.156.1)，JetBrains | Windows 词岛与字体窗口使用 0.156.1；随包提供 skiko-awt、Windows x64 runtime JAR 及原生绘制资源 | Apache-2.0；[完整文本](licenses/Apache-2.0.txt) 与 [Skiko NOTICE](licenses/Skiko-NOTICE.txt) |
| [Skia](https://skia.org/)，Google 与 contributors | Skiko 原生库中的绘制引擎 | BSD-3-Clause；附带 [许可全文](licenses/Skia-LICENSE.txt) |
| [Kotlin / kotlinx.coroutines](https://github.com/JetBrains/kotlin)，JetBrains | 编译工具、宿主标准库与宿主协程运行库 | Apache-2.0；[完整文本](licenses/Apache-2.0.txt) |
| [PF4J](https://github.com/pf4j/pf4j)，Decebal Suiu | 编译使用 3.12.0，由宿主提供 | Apache-2.0 |
| [BASS](https://www.un4seen.com/)，Un4seen Developments | Salt Player 宿主初始化并提供；插件只通过 JNA 调用，不随包分发 BASS | 由宿主及其 BASS 许可覆盖 |
| [Gradle](https://github.com/gradle/gradle)，Gradle contributors | Wrapper 来自 SPW API 0.1.0-dev20，构建使用 9.8.0 | Apache-2.0；Wrapper 自带声明保留，发行包不内嵌 Gradle 发行版 |

运行时所用 Windows 和 Java 由其原供应方提供，遵循各自条款。插件不附带音乐、封面或歌词内容，也不改变这些内容的权利归属。

## 分发

插件 `.spmod` 内含 LICENSE、NOTICE、本文件与 licenses 目录；对应完整源码作为独立 ZIP 附件提供（含构建脚本与 Wrapper）。转发二进制时保留这些材料；修改后重新构建也应提供对应源码，保留署名并说明改动。不得对 CC BY-SA 内容追加限制该许可权利的条款或技术措施。

## SPW Lyrics Island 合并发行版补充

- `modules/lyrics`（SPW Lyrics）：Copyright (C) 2026 GaBoron，MIT License，全文见 `licenses/SPW-Lyrics-MIT.txt`。
- [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)：1.9.0 的 core-jvm 与 json-jvm 随包分发，采用 Apache-2.0，用于 JSON 与歌词数据序列化。[原始 NOTICE](licenses/kotlinx-serialization-NOTICE.txt)
- [OpenCC4J](https://github.com/houbb/opencc4j)：1.14.0、Heaven 0.13.0、NLP Common 0.0.5 随包提供繁简与字形匹配，采用 Apache-2.0。OpenCC4J 的词典含 OpenCC 数据。
- `modules/tag-workbench`（SPW Tag Workbench）：Copyright (C) 2026 salt-workshop contributors，GPL-3.0-only，嵌入后的完整声明见 `classes/licenses/tag-workbench/`。
- 合并层 `modules/combined` 只协调各内部模块的启动、停止、页面和播放回调，不改变上游模块的许可。

对应源码 ZIP 与同一构建的 `.spmod` 一起分发。

## Windows x64 包中的其他依赖与数据

下列 JVM 依赖位于 `lib/`，保留 JAR 内原始声明，公共许可见 [Apache-2.0](licenses/Apache-2.0.txt)。

| 项目 | 随包组件及版本 |
| --- | --- |
| 桌面 API 与注解 | JBR API 1.5.0、API Guardian 1.0.0、Error Prone Annotations 2.27.0 |

Salt UI 3.1.0-alpha02 由 SPW 1.20 提供。

Skiko 的 Windows 原生绘制库及 ICU 数据使用的第三方许可集中在 [licenses/skia/](licenses/skia/)，涵盖 ICU、HarfBuzz、FreeType、D3D12 Memory Allocator、Wuffs、libpng、libjpeg-turbo、libwebp、zlib 和 Expat。

`QqDesLike.kt` 将 Lyricify Lyrics Helper 的 QRC 解密例程改写为 Kotlin，Copyright 2023 XY Wang, WXRIW，采用 Apache-2.0。[对应源码](https://github.com/WXRIW/Lyricify-Lyrics-Helper/blob/3f4eeff7baf1b744c506a2456996b4a0e0307849/Lyricify.Lyrics.Helper/Decrypter/Qrc/DESHelper.cs)

英文打轴词表 `classes/syllables/en-us.txt.gz` 来自 SPW Lyrics 的离线生成脚本 `modules/lyrics/gradle/generate-english-syllables.py`。音节数使用 [CMU Pronouncing Dictionary](https://github.com/cmusphinx/cmudict/tree/74790861f652b15e4ac49015a90074ad62a27690) 核对，附 [CMU 许可](licenses/cmudict.txt)。拼写边界来自 Grady Ward 的 [Moby Hyphenation List](https://www.gutenberg.org/ebooks/3204)，脚本使用[固定版本](https://github.com/Hyneman/moby-project/tree/672f6bdca054c42d375f065ffee87e8ceba0c242/moby/mhyph)。
