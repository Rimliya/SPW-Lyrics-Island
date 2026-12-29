## SPW Lyrics Island 1.13.0 · SPW 1.21 适配

**适用于 Windows x64、SPW 1.21.0、Workshop API dev25 和 Java 25。** 仍在使用 SPW 1.20 / dev24 的用户请保留 [v1.12.4](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.12.4-BASS-GPU)。

### 歌词显示

- 接入播放器的原生歌词时钟和 TTML 播放。多语 TTML 优先使用简体中文，修复冷启动重复读取和播放器重新传送歌词后丢失译文的问题。
- 长间奏会提前预告下一句，末句结束后回到曲名。拖动进度后重新定位当前行。修正连续长句的结束时间、LRC 全曲偏移和时间边界。
- 优先采用播放器选定的本地歌词来源，保留明确保存的手动选择。外部音源仍独立输出，暂时发送失败时会有限次重试。

### 搜索和编辑

- 批处理支持按标题、歌手、专辑和状态筛选，可直接选择筛选结果。原文编辑框新增歌词时间与标签高亮。
- 改进 QQ 搜索的超时处理，过滤占位译文。自动匹配分批比较录音和时长，在 AMLL 索引刷新后复查候选。手动选词写入失败时显示错误并尝试恢复原记录。

### 桌面词岛和 OBS

- 新增默认关闭的「词岛振动」。开启后，强低频节拍带动桌面轮廓伸缩，文字、控件和 Spout2 输出保持原位。低性能模式下停用。
- 自定义外形和位置随更新保留。找不到窗口时可用「找回词岛」。封面解码失败时尝试读取内嵌封面。减少重复字形扫描。
- 继续使用 BASS 与 Spout2。**已使用 v1.12.4 配套 OBS Lua 脚本的用户无需更换脚本或重建场景。**

### 安装

在创意工坊的插件管理中直接导入 `spw-lyrics-island-1.13.0-BASS-GPU.spmod`，然后重启 SPW。只启用一个合并包，无需清空原有歌词缓存。`-source.zip` 为对应源码。

[安装与回退](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.13.0-BASS-GPU/docs/installation.md) · [上游审阅](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.13.0-BASS-GPU/docs/upstream-review-20261230.md)
