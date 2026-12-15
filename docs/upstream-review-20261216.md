# 1.11.0-test.3-BASS-GPU 上游审阅

2026-12-16，从已联测的 `a6c0d3e`（test.2）开始，保留 Windows x64、SPW 1.20.0、Workshop API dev24、Java 25 组合。此版本供测试，正式版仍为 1.10.2。

## 用户可见的改动

- 手动搜索可按逐字、逐行、普通、未知和元数据筛选。点击「应用歌词」右侧箭头，可以为当前曲目单独勾选正文、翻译、音译。仅改变播放内容，完整歌词留在缓存中。写入歌曲文件仍需在编辑页确认。
- 插件设置新增「默认获取歌词内容」。默认顺序沿用正文、翻译、音译。可调换翻译和音译的先后，也可只保留一个副行或只显示正文。已手动指定的组合独立保存。
- 打轴改用离线英文音节词表。重新分词尽量沿用已有时间点，支持文本格式化、撤销和重做。使用宿主 BASS 与 test.2 的宿主位图转换。
- 多行歌词复用同一时间段的选行结果，跳转时优先准备当前行。词岛完全收起时暂停桌面绘制。暂停播放或隐藏且无需 Spout 频谱约半秒后，停止实时采集。Spout 开启时仍独立供帧。
- 标签工作台减少前置 ID3 和 DFF 重写时的整文件复制，保留未解析帧及带描述的注释。网络盘元数据编辑用实际写入句柄检查权限，打开时不截断。工作台在刷新临时文件或原子替换失败时报告错误，原文件留在原处。占用文件或不支持原子替换的共享目录可能需要先关闭占用程序或在本地副本上保存。

## 对比范围与取舍

| 上游 | 核对范围 | 合入和调整 |
| --- | --- | --- |
| [SPW-island](https://github.com/GaBoron/SPW-island/compare/5b20380...2d0910f) | 5b20380 → 2d0910f | 选取 a395b9b、6807dc6、260d783、2eb3d53、0f99428、18f870e、9358ba3、6af26b6 的相关 JVM 改动。配合自定义形状、Spout、画布回收、宿主主题和已有 GPU 采集接口。未替换原生纹理队列、插件入口和播放模式菜单。 |
| [SPW-Lyrics](https://github.com/GaBoron/SPW-Lyrics/compare/891daeb...d7b56ae) | 891daeb → d7b56ae | 选取 089ce46、e37dda1、90613c3、78a6798、891f90b、04fe71f 的相关功能。沿用本地歌词相似度重验、取消旧请求和暂停时钟。保留现有元数据编辑流程，不引入独立批量写入、教程或额外 JMX 接口。 |
| [SPW-Tag-Workbench](https://github.com/univers629/SPW-Tag-Workbench/compare/afde95f...50af8ec) | afde95f → 50af8ec | 选入读写、容器探测、QRC、波形、ReplayGain 扫描与取消逻辑及相关错误翻译。保留嵌入入口、宿主接入及原有原生库加载。未移植独立侧栏和宿主标题栏挂钩。 |

范围终点用于记录本次核对位置。下次同步应逐项比对未移植的功能。

## 审计结论与复核

1. 上游 Spectrogram 将两个 BASS 句柄改成指针。本机 SPW 的 x64 BASS 使用合成 WAV 和 80 字节预填缓冲区调用 BASS_ChannelGetInfo，写入到第 40 字节，文件名指针位于偏移 32。保留两处 40 字节 JNA 映射，并测试一致性。波形读取按浮点样本数乘以 4 传入字节长度。参见 [BASS_CHANNELINFO](https://www.un4seen.com/doc/bass/BASS_CHANNELINFO.html) 和 [BASS_ChannelGetData](https://www.un4seen.com/doc/bass/BASS_ChannelGetData.html)。
2. 上游写入失败回退路径会先删除目标。移植时取消此行为，保留暂存、回读验证和同目录原子替换。测试覆盖目标被占用、损坏或不支持的 ID3 标签、未知帧与多条注释、跨缓冲区的模拟 AAC 数据逐字节比对。
3. 自动打轴当前使用额外解码程序、ONNX Runtime、DirectML 和约 417 MiB 的 HubertFA / HTDemucs 模型。此次没有引入这些组件或下载器，后续需单独验证 BASS 音频输入、模型分发、取消与草稿恢复。
4. 运行根项目的 test、combinedChecks、spoutChecks、plugin 和 scripts/verify-spmod.ps1。真机复测重点为 OBS 独立输出、悬停后唤醒、液态玻璃弹窗、手选内容切歌恢复、打轴频谱与网络共享写入。自动化结果不覆盖全部现场行为。请用音频副本测试写入。
