# 上游审阅与 OBS 场景滤镜预览

本地合并版 `1.12.2-test.1-BASS-GPU` 以 `7fc7d74` 为基线。对照[上一轮审阅](upstream-review-20261222.md)，本次主要处理 OBS 输出。安装与回退见[配套滤镜说明](../modules/island/obs/README.md)。

| 项目 | 审阅范围 | 本次处理 |
| --- | --- | --- |
| [灵动词岛 3.2.0](https://github.com/GaBoron/SPW-island/compare/dceb93a...83d5dba) | 16 个提交，87 个文件 | 参考场景效果、按需绘制、脚本导出和断线处理，继续使用现有 Spout2 发送器 |
| [SPW Lyrics 5.0.1](https://github.com/GaBoron/SPW-Lyrics/compare/bc5adb7...4e08441) | 22 个提交，98 个文件 | 记录匹配、词源、歌词接口和差异视图变化，保留合并版的匹配和可选来源设置 |
| [标签工作台](https://github.com/univers629/SPW-Tag-Workbench/commit/50af8ec) | 仍为 `50af8ec` | 无新增提交 |

## 画面怎样到达 OBS

[词岛 3.2.0 的 OBS 实现](https://github.com/GaBoron/SPW-island/blob/v3.2.0/docs/obs.md)可以只用 OBS 自带的 Lua 支持。发送端将裁剪过的像素和可选遮罩写到 Windows 共享内存，接收[脚本](https://github.com/GaBoron/SPW-island/blob/v3.2.0/src/main/resources/spw-island.lua)复制数据并上传纹理。用户可以添加独立来源，也可以在场景滤镜中采样视频背景。没有可见接收端时停止额外绘制。

合并版沿用 Skia 离屏光栅化和 D3D11 共享纹理。跨进程传递使用 Spout2，发送端仍要用 CPU 绘制并上传像素。普通来源可独立移动、裁切、调整层级，也能供 OBS 以外的 Spout 应用接收。普通来源无法直接读取已经合成的下层场景。两种方案的开销取决于纹理面积、刷新频率、材质、接收方式和显卡，不能从 Lua 或 C++ 的语言名称推断实际性能。

新增的 [SPW-Spout-Scene.lua](../modules/island/obs/SPW-Spout-Scene.lua) 在 OBS 内部按名称创建私有 Spout2 Capture，以预乘 Alpha 接收当前纹理。OBS 的着色器在词岛轮廓内采样场景，提供背景模糊、折射、边缘高光和深色底透光。词岛外保留原场景。脚本不会回传场景内容，也不依赖独立词岛的共享内存协议。用现有 Alpha 估算轮廓可以兼容旧发送器，极低透明度或镂空材质与专用遮罩会有差异。

## 可选的按需发送

- 原来的 Spout2 开关和名称不变。新增 `spout_scene_only` 默认关闭。普通接收端没有配套的渲染通知，需保持关闭。
- 开启后，活动滤镜每隔约 250 毫秒向同一 Windows 会话的具名事件发送一次信号。发送器非阻塞检查事件，超过 1.8 秒没有信号后释放输出。多个同名滤镜可共享一个发送器。这个通知不负责身份验证。避免启动两个同名发送器。
- 预览或投影也可能触发渲染。滤镜关闭、发送器退出或名称不匹配时显示原场景。恢复时允许短暂的初始化时间。
- 静态暂停约 1.5 秒后降至每秒一次，继续播放、跳转或修改设置时唤醒。流光、时钟等动态效果继续更新。发送调度按纳秒计算下一帧，避免把绘制耗时重复扣减。
- [OBS Spout2 插件 1.15.0](https://github.com/Off-World-Live/obs-spout2-plugin/releases/tag/1.15.0) 需要 OBS 33 或更新版本，接收时使用 Spout 访问锁，打开共享纹理失败后会重试。这个接收插件的版本与合并版自带的原生发送桥相互独立。
- 发送桥静态链接的 [Spout2 SDK](https://github.com/leadedge/Spout2/releases/tag/2.007.018) 从 2.007.017 升至 2.007.018。仅更新原有 15 个 DirectX 11 依赖文件和对应许可，保留桥接接口、像素格式及原有的显卡选择。无需在系统中另装 Spout 工具套件。

## 单独评估的变更

[词岛 3.2.0](https://github.com/GaBoron/SPW-island/releases/tag/v3.2.0) 合并了前景取色选项并移除旧键，未自动迁移。还调整了逐字动效、双显卡检测、翻译与音译识别，并加入强制唤醒快捷键。这个预览保留当前桌面样式、快捷键与配置格式。

[SPW Lyrics 5.0.0](https://github.com/GaBoron/SPW-Lyrics/releases/tag/v5.0.0) 增加 LRCLIB、LunaBeat、Unison、酷我和 PetitLyrics，使用录音匹配与歌词质量筛选，移除手动来源排序，默认仅启用四个原有来源。[5.0.1](https://github.com/GaBoron/SPW-Lyrics/releases/tag/v5.0.1) 增加语义差异视图和默认关闭的本地 HTTP/SSE 接口，通过进程内 JMX 分别给出翻译和音译。这些功能涉及用户的匹配习惯和接口兼容性，未随本次 OBS 变更合入。
