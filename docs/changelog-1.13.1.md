## SPW Lyrics Island 1.13.1 · 长句渲染与歌词工作台优化

**适用于 Windows x64、SPW 1.21.0、Workshop API dev25 和 Java 25。** 仍在使用 SPW 1.20 / dev24 的用户请保留 [v1.12.4](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.12.4-BASS-GPU)。

### 桌面词岛与 OBS

- 显示逐字歌词时，跳过长句中不可见的片段。暂停、回拖和反复查看同一句时，复用已计算的文字布局、字形和动效数据。
- 减少玻璃轮廓、描边和进度条渐变的重复计算。原有的外形、文字对齐和低音振动设置可以沿用。
- **使用 v1.13.0 或 v1.12.4 配套 OBS 脚本的用户无需更换脚本或重建场景。** 透明输出和按场景发送的设置保持不变。

### 歌词工作台

- 切换页面时，指示线随所选标签移动。展开面板和更新批处理进度时增加短过渡。在 Windows 中关闭动画效果后，重新打开工作台即可跳过这些动画。
- 合并多歌手匹配中的重复比较，减少搜索和批处理时的临时内存分配。自动匹配规则和手动选词优先级保持不变。
- 优化 BASS 打轴频谱的计算，保留原来的分频和峰值显示。重复读取 TTML 歌词时复用解析器工厂，继续优先显示简体译文。

### 更新方法

在 SPW「创意工坊 / 插件管理」导入 `spw-lyrics-island-1.13.1-BASS-GPU.spmod`，然后完全退出并重新打开 SPW，以加载新版原生组件。只启用一个合并包。无需清空歌词缓存或重新选词。`-source.zip` 为对应源码。

[安装与回退](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.13.1-BASS-GPU/docs/installation.md) · [上游审阅](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.13.1-BASS-GPU/docs/upstream-review-20270102.md)
