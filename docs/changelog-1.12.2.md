## SPW Lyrics Island v1.12.2-BASS-GPU

适用于 Windows x64、Salt Player for Windows 1.20.0、Workshop API dev24 和 Java 25。SPW 1.19 / dev23 请继续使用 [v1.10.2](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.10.2-BASS-GPU)。

### OBS 场景滤镜

- 词岛现在可以折射或模糊下方的直播画面。也可以切回原始透明画面。位置、缩放和效果强度都在 OBS 中调节，桌面词岛的外观不变。
- 在 SPW 的「OBS / Spout2 输出」中点击「导出并打开 OBS 滤镜目录」。在 OBS「工具 → 脚本」加载 [SPW-Spout-Scene.lua](https://raw.githubusercontent.com/Rimliya/SPW-Lyrics-Island/v1.12.2-BASS-GPU/modules/island/obs/SPW-Spout-Scene.lua)，再给目标**场景**添加「SPW 词岛 · 直播背景」效果滤镜。请隐藏原有的词岛画面，避免显示两份。
- 滤镜在 OBS 内处理场景，使用已有的 Spout2 纹理。无需桌面捕获或 WebSocket，音频仍在 OBS 中单独配置。[图像设置与回退方法](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.12.2-BASS-GPU/modules/island/obs/README.md)

### 按需输出与帧调度

- 单独使用配套滤镜时，可开启「仅在 OBS 场景滤镜使用时发送」。停止渲染约两秒后释放发送器，重新渲染时自动恢复。预览、投影和嵌套场景也可能保持渲染。首次启动需要短暂预热。
- **原有 Spout2 Capture 用户无需更换来源。** 如果还在用普通来源或其他接收程序，请让上述选项保持默认关闭。透明来源使用预乘 Alpha。
- 改进 30 和 60 FPS 的发送调度。暂停后，静态画面稳定下来会降至每秒一帧。流光、时钟等动态内容继续刷新。

### 安装与兼容性

- 在 SPW 创意工坊导入 `spw-lyrics-island-1.12.2-BASS-GPU.spmod`，只启用一个合并版并重启 SPW。升级可沿用原有设置。另附的 `-source.zip` 供查阅源码。
- 发送端内置 [Spout2 SDK 2.007.018](https://github.com/leadedge/Spout2/releases/tag/2.007.018)。OBS 接收插件需单独安装。OBS 33 及以上可用 [Spout2 Capture 1.15.0](https://github.com/Off-World-Live/obs-spout2-plugin/releases/tag/1.15.0)，OBS 32 及更早版本请按接收插件作者的建议使用 [1.13.0](https://github.com/Off-World-Live/obs-spout2-plugin/releases/tag/1.13.0)。
- 这次参考了灵动词岛的场景滤镜设计。两个项目使用不同的传输方式，请使用本合并版配套的脚本。[上游审阅与选入范围](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.12.2-BASS-GPU/docs/upstream-review-20261225.md)
