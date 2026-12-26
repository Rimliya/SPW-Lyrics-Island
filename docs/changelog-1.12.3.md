## SPW Lyrics Island v1.12.3-BASS-GPU

这版主要降低 Spout2 发送开销，并减少 OBS 切换场景时的卡顿。保留原有帧率、画布分辨率、歌词样式和音频设置。

### 画面与性能

- **透明区域减少重复上传。** Skia 会清掉上一帧的词岛，D3D11 更新新旧画面占用的行。歌词变短、翻译行消失或画布尺寸变化时，原来的区域也会清干净。上下透明留白越多，节省的传输量越大。
- **同一发送器只建立一个私有接收器。** 同一份 Lua 脚本下，各场景仍可保留自己的位置、缩放、模糊和玻璃效果。切离约一秒后，没有滤镜继续使用的接收器会释放。预览、嵌套场景和投影也可能保持渲染。
- **移除滤镜时释放着色器。** 避免反复添加和删除滤镜时累积着色器缓存。缺少 Spout2 Capture 接收插件时，滤镜保留原场景，不唤醒按需发送器。
- **减少后台重复工作。** 桌面与离屏绘制会复用当前歌词的布局查询结果。在桌面隐藏且 OBS 无需输出时，跳过频谱数据读取。Spout2 与桌面共用调度时，会跳过过早的唤醒。
- **保留流光画质。** 只在进度填充完全覆盖的区域减少流光绘制，保留边缘和抗锯齿。直角矩形和圆角为零的样式沿用完整绘制。
- **修正帧统计。** 接收器长时间占用共享纹理时，跳过的帧会记为丢帧。首次启动和长时间切离后的重连仍有预热时间。[测试方法与结果](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.12.3-BASS-GPU/docs/performance-1.12.3.md)

### 更新方法

1. 适用于 Windows x64、SPW 1.20.0、Workshop API dev24 和 Java 25。导入 `spw-lyrics-island-1.12.3-BASS-GPU.spmod` 并重启 SPW。另附的 `-source.zip` 供查阅源码。
2. **已经使用「SPW 词岛 · 直播背景」滤镜的用户**，请重新导出或下载 [SPW-Spout-Scene.lua](https://raw.githubusercontent.com/Rimliya/SPW-Lyrics-Island/v1.12.3-BASS-GPU/modules/island/obs/SPW-Spout-Scene.lua)。备份旧脚本并退出 OBS 后，可将未自定义的旧脚本替换到原路径，再启动 OBS。不要同时加载两份。[脚本更新与回退](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.12.3-BASS-GPU/modules/island/obs/README.md)
3. 使用普通 Spout2 Capture 来源的用户无需安装脚本，请保持「仅在 OBS 场景滤镜使用时发送」关闭。此版沿用 Spout2 SDK 2.007.018，OBS 接收插件仍独立安装。
