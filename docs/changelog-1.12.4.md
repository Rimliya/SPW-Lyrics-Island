## SPW Lyrics Island v1.12.4-BASS-GPU

**使用 OBS「SPW 词岛 · 直播背景」滤镜的用户，请更新配套 Lua 脚本。** 修复 OBS 正在绘制词岛时，添加第二个同类滤镜可能卡死的问题。普通 Spout2 Capture 来源无需调整。

- 创建滤镜时不再等待 OBS 图形锁。首次绘制时才编译着色器，未显示过的滤镜无需分配这部分资源。
- 删除滤镜时，待释放的纹理和着色器会交给图形线程处理。卸载脚本时也会清理剩余资源。滤镜已脱离场景时，跳过依赖原场景的绘制操作。
- 延续 [1.12.3 的发送端优化](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.12.4-BASS-GPU/docs/performance-1.12.3.md)，保留同名发送器的接收器复用、按需输出和独立的场景参数。没有更改音频、帧率、输出尺寸或 Spout2 SDK。

### 更新方法

1. 在 Windows x64、SPW 1.20.0、Workshop API dev24 和 Java 25 环境中，导入 `spw-lyrics-island-1.12.4-BASS-GPU.spmod` 并重启 SPW。另附的 `-source.zip` 用于查阅源码。
2. 已加载场景滤镜的用户，先记下原脚本路径并退出 OBS，备份旧文件。重新导出或下载 [SPW-Spout-Scene.lua](https://raw.githubusercontent.com/Rimliya/SPW-Lyrics-Island/v1.12.4-BASS-GPU/modules/island/obs/SPW-Spout-Scene.lua)，将未经自定义的旧脚本替换在原路径。下次启动 OBS 即可沿用原有滤镜。请勿同时加载两份脚本。[详细说明](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.12.4-BASS-GPU/modules/island/obs/README.md)
