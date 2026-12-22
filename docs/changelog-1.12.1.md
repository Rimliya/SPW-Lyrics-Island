## SPW Lyrics Island v1.12.1-BASS-GPU

适用于 Windows x64、Salt Player for Windows 1.20.0、Workshop API dev24 和 Java 25。SPW 1.19 / dev23 请继续使用 [v1.10.2](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.10.2-BASS-GPU)。

### 播放队列

- 修复首次展开播放队列时，桌面词岛窗口可能跳动或改变大小的问题。开启「控制播放队列」后，词岛会根据当前屏幕工作区、歌词位置和宽度提前留出列表空间。收起时，预留的透明区域不会拦截点击。
- 「控制播放队列」仍默认关闭。关闭此功能后，词岛会在布局稳定后回收多余空间。
- 桌面展开的队列不会出现在独立的 Spout2 输出中。在 OBS 中使用 **Spout2 Capture** 时，请将合成模式设为 **Premultiplied Alpha（预乘 Alpha）**。

### 兼容性与更新

- 加强安装包检查，避免重复打包宿主提供的 JNA、Kotlin 标准库和协程核心库。本版未接入上游新增的可选遥测。
- 在 SPW 创意工坊中导入 `spw-lyrics-island-1.12.1-BASS-GPU.spmod`，只启用一个合并版并重启 SPW。从 1.12.0 升级可沿用原有设置和授权。另附的 `-source.zip` 供查阅源码。
