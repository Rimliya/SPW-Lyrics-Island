# OBS 透明词岛（Windows x64）

合并版保留桌面词岛并提供独立的 Spout2 发送器。普通透明来源按下文设置。需要直接模糊或折射 OBS 场景时，参阅[直播背景滤镜与按需发送](../obs/README.md)，同一场景只需显示一种词岛。

## 使用

1. 将 `.spmod` 插件包导入 SPW，启用插件（OBS 输出仅在 Windows 生效）。
2. **OBS / Spout2 输出** 默认已开启；不需要时在同一设置页关闭即可。
3. OBS 33 及更高版本推荐安装 [obs-spout2-plugin 1.15.0](https://github.com/Off-World-Live/obs-spout2-plugin/releases/tag/1.15.0)，然后重启 OBS。OBS 32 及更早版本请按官方说明使用兼容版本。
4. OBS 添加 **Spout2 Capture**，发送器选择 `SPW Lyrics Island`。
5. 合成模式选择 **Premultiplied Alpha（预乘 Alpha）**。画布空白处透明，无需色度键。
6. 要验证透明效果，在词岛下方添加一个亮色的「色源」。若词岛外仍显示黑色矩形，检查 Spout2 捕获属性，将「不透明」改为「预乘 Alpha」。

只需 OBS 接收插件，无需另装整套 Spout 软件。视频不包含音频；在 OBS 单独配置音乐音频源。

## 输出行为与设置

- 默认开启；默认名称 `SPW Lyrics Island`、30 FPS、1280×512 透明画布。
- 默认关闭「仅在 OBS 场景滤镜使用时发送」。普通 Spout2 接收软件请保持此项关闭。暂停约 1.5 秒后，静态词岛每秒刷新一次，流光等动态效果保持原有节奏。
- 词岛保持收起状态并居中；封面、频谱、翻译、逐字动画、颜色和形状沿用原设置。
- 桌面隐藏、暂停隐藏、全屏隐藏、鼠标避让、拖动及悬停展开不影响 OBS 输出。
- 暂停保留当前内容，无歌曲显示原版空闲状态。普通模式下可通过独立 Spout2 开关停止输出。按需模式下，滤镜停止渲染约 2 秒后也会停发。
- 关闭“显示词岛”或按 Ctrl+Shift+D 只隐藏桌面词岛。Spout2 实际发送时仍可显示实时频谱。桌面隐藏且输出停止时，词岛释放频谱采集。
- 背景播放进度（注水 / 边缘细线）、封面取色、固定宽度、内置苹方默认字体和自定义歌词字体同样作用于 OBS 画面。
- “重置设置”会同时把 Spout2 设置恢复默认（输出开启、30 FPS）。
- 可选 30 FPS / 60 FPS，默认 30 FPS；低性能模式约 15 FPS。目标帧率是上限，不保证重负载下达到。
- 右键 / 托盘菜单新增「Spout2 输出」开关；关闭后离屏渲染、光栅化与发送线程全部停止，桌面词岛隐藏时频谱采集也会停止，可随时再打开。
- 双击词岛仍是播放 / 暂停；单击不会再切换输出。
- AMLL 封面流光在 Spout2 中先计算平滑底色，再按输出尺寸合成颗粒、明暗、进度和轮廓。文字和封面图标继续按输出分辨率绘制。
- 画布宽度 320–3840、高度 128–2160；歌词长度变化不会改变发送纹理尺寸。
- 最多 2 倍绘制缩放，超出画布的内容等比适配；屏幕 DPI 不决定输出分辨率。
- 显卡编号是 DXGI 索引，`-1` 自动，`0` 为第一张 DXGI 显卡。插件与 OBS 必须使用同一张显卡。
- 名称使用可打印 ASCII 字符；名称冲突时 Spout 分配后缀，请在 OBS 选择实际名称。

初始化或设备故障只停止该次输出并提示；修正设置后重新开关输出即可重试。

## 构建与验证

合并版使用 JDK 25、Visual Studio C++ Build Tools、Windows SDK 和 CMake。1.12.4 的发送桥仍使用 [Spout2 SDK 2.007.018](https://github.com/leadedge/Spout2/releases/tag/2.007.018)。
通过 `JAVA_HOME` 指定 JDK 25 即可，无需更改系统默认 Java。

```powershell
.\gradlew.bat plugin --no-daemon
cmake -S modules/island/native/spout -B modules/island/build/native-check -A x64 -DSPW_SPOUT_PROBE=ON
cmake --build modules/island/build/native-check --config Release
python modules/island/src/test/python/native_checks.py
.\gradlew.bat spoutBenchmark -PbenchCanvas=1280x512 -PbenchHz=60 --no-daemon
.\gradlew.bat spoutSoak -PsoakSeconds=660 --no-daemon
```

输出在 `build/distributions`。源码包包含原生桥、固定版本 SDK 必需源码及许可。
`spoutChecks` 检查离屏绘制，`native_checks.py` 逐像素检查真实共享纹理。系统已安装 LuaJIT 2.1 时，可以在仓库根目录运行 `luajit modules/island/src/test/lua/scene_receivers.lua` 单独检查接收器的复用、释放和异常处理。
`spoutBenchmark` 使用合成文字、隐藏桌面词岛和真实发送线程，默认运行 32 秒。`benchHz` 设置模拟的桌面调度上限，`benchCanvas` 设置输出尺寸。计时结果见 [1.12.3 性能测试](../../../docs/performance-1.12.3.md)。
`spoutSoak` 使用合成播放状态，不能替代真实 SPW 回调验收；发送器为 `SPW Spout Verification`。
发送过程中每 10 秒向标准输出记录 `[SPW Spout]`，包含成功提交的 FPS、发送计数、丢弃数、准备、排队、绘制和上传耗时。

## 历史合并说明

- 上游 0.13 / 0.14 新增实验性液态玻璃背景、重复 GPU 适配器处理、强制逐字歌词与统一玻璃窗口。
  本 fork 原样接收这些功能；Spout2 仍使用独立的 Java2D 离屏 `IslandPanel`，与桌面 GPU 绘制互不影响。
- 上游 0.11 起歌词布局改为“当前行同步测量 + 后台预热后续行”。`SpoutRenderer` 每帧调用 `prepareLyrics`，
  并使用自己的 `IslandPanel` 预热线程；关闭或重配置输出时释放该线程。
- 上游 0.12 的 `IslandWindow.tick()` 在桌面隐藏时提前返回。Spout2 帧在该返回之前生成，
  帧间隔取桌面调度与 Spout2 目标帧率的较小值，因此全屏 / 暂停 / 关闭显示时仍按设定帧率输出。
- 原生桥 `spw-spout.dll` 与接口未变；`0.10.0-spout.1` 中的 `SystemUiFont` 空字体快速路径已被上游同等实现取代，不再单独修改。

## 实现边界

1.12.4 调整了 OBS 滤镜的资源生命周期。在 OBS 33.0.3 中，创建、销毁与绘制回调均受 [Lua 来源锁](https://github.com/obsproject/obs-studio/blob/33.0.3/shared/obs-scripting/obs-scripting-lua-source.c#L179-L254)保护。添加滤镜时，如果创建线程等待图形锁，而图形线程正在等待[进入绘制回调](https://github.com/obsproject/obs-studio/blob/33.0.3/shared/obs-scripting/obs-scripting-lua-source.c#L422-L443)，两个线程就无法继续。脚本改为在首次绘制中编译着色器，把待销毁的纹理和着色器交给下一次 `script_tick`。OBS 会先[注销来源类型，再调用脚本卸载函数](https://github.com/obsproject/obs-studio/blob/33.0.3/shared/obs-scripting/obs-scripting-lua.c#L1173-L1204)，这时再清理尚未处理的资源。脚本仍按滤镜分别保留着色器参数。

1.12.3 的 Skia 发送路径会记录上下两侧的透明行数。首帧与尺寸变化时完整上传，后续更新上次成功提交与当前词岛占用行的并集。接收端占用纹理而跳过的帧计入丢帧，不改变已提交范围。Java2D 兼容路径始终完整上传。原始 `spw_spout_send` 入口继续可用。详见[性能测试与回归范围](../../../docs/performance-1.12.3.md)。

默认路径在 Swing 事件线程准备布局和动画快照，发送线程用 Skia 光栅表面直接写入原生预乘 BGRA8 缓冲区，调用 `spw-spout.dll` 上传到 D3D11 共享纹理。Java2D 只用于兼容回退。OBS 端通过显卡共享纹理接收，发送端仍有 CPU 绘制与纹理上传。
最多三个可复用像素数组和一帧待发送数据，忙时替换旧待发送帧。
关闭、重配置、退出时均在原生所属线程释放设备与发送器。
