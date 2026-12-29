## SPW Lyrics Island 1.13.0 · SPW 1.21 适配

**适用于 Windows x64、SPW 1.21.0、Workshop API dev25 和 Java 25。** 仍在使用 SPW 1.20 / dev24 的用户请保留 [v1.12.4](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.12.4-BASS-GPU)。

### 歌词显示

- 接入播放器的原生歌词时钟和 TTML 播放，多语 TTML 优先显示简体中文。修复冷启动时重复读取歌词、播放器重新发送歌词后译文消失的问题。
- 长间奏时提前预告下一句，末句结束后显示曲名。拖动进度后重新定位当前行。修正连续长句的结束时间、LRC 全曲偏移和时间边界。
- 手动保存的选择仍然优先。未手动选词时，跟随播放器选定的本地歌词来源。外部音源仍独立输出，发送失败后最多重试三次。

### 搜索和编辑

- 批处理支持按标题、歌手、专辑和状态筛选，可一键选中筛选结果。原文编辑框会高亮歌词时间和标签。
- 改进 QQ 搜索超时处理，过滤占位译文。自动匹配会分批比较录音信息和时长，并在 AMLL 索引刷新后复查候选。
- 手动选词保存失败时会显示错误，并尝试恢复原记录。

### 桌面词岛和 OBS

- 新增「词岛振动」，默认关闭。开启后，桌面词岛的轮廓会随强低频节拍伸缩，文字和控件保持原位。低性能模式下停用，Spout2 输出不受影响。
- 自定义外形和位置随更新保留。找不到窗口时可用「找回词岛」。封面解码失败时会尝试读取内嵌封面。减少了重复的字形扫描。
- 继续使用 BASS 与 Spout2。**已使用 v1.12.4 配套 OBS Lua 脚本的用户无需更换脚本或重建场景。**

### 安装

在创意工坊的插件管理中导入 `spw-lyrics-island-1.13.0-BASS-GPU.spmod`，然后重启 SPW。请只启用一个合并包，无需清空原有歌词缓存。`-source.zip` 为对应源码。

[安装与回退](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.13.0-BASS-GPU/docs/installation.md) · [上游审阅](https://github.com/Rimliya/SPW-Lyrics-Island/blob/v1.13.0-BASS-GPU/docs/upstream-review-20261230.md)
