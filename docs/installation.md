# 安装与更新

| Windows x64 宿主 | 版本 | 安装文件 |
| --- | --- | --- |
| SPW 1.21.0 / dev25 | [v1.13.1 正式版](changelog-1.13.1.md) | `spw-lyrics-island-1.13.1-BASS-GPU.spmod` |
| SPW 1.20.0 / dev24 | [v1.12.4 正式版](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.12.4-BASS-GPU) | `spw-lyrics-island-1.12.4-BASS-GPU.spmod` |

1. 上表两个包均使用 Java 25。SPW 1.19 / dev23 请使用 [v1.10.2-BASS-GPU](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.10.2-BASS-GPU)。
2. 按宿主版本选择一个 `.spmod`，无需解压。需要已发布的版本时，请按[正式版页面](https://github.com/Rimliya/SPW-Lyrics-Island/releases/latest)标注的版本选择附件。
3. 在 SPW 的创意工坊 / 插件管理中选择本地安装或导入。
4. 启用插件。设置页会同时出现“灵动词岛”“SPW Lyrics”和“音乐标签工作台”；顶部歌词入口默认打开标签工作台。

只安装这一个合并包。不要同时保留旧的词岛、歌词或标签工作台插件，否则播放回调或页面入口可能被重复注册。

## OBS 画面（可选）

- 已经使用 **Spout2 Capture** 的用户可以沿用原设置。需要透明背景时，选择预乘 Alpha。请保持「仅在 OBS 场景滤镜使用时发送」关闭。
- 需要词岛玻璃折射或模糊直播背景时，在「OBS / Spout2 输出」中点「导出并打开 OBS 滤镜目录」。从 OBS「工具 → 脚本」加载 `SPW-Spout-Scene.lua`，给目标场景添加「SPW 词岛 · 直播背景」滤镜，并隐藏场景中重复的词岛来源。只用该滤镜时可开启按需发送。[滤镜设置、依赖和回退方法](../modules/island/obs/README.md)

## 更新已有安装

更新前保留现用安装包、三份配置和手动选词记录。回退时同时核对 SPW 和插件版本，退出播放器后再替换文件。v1.13.1 沿用已有歌词目录，无需清空手动缓存。

已使用 v1.13.0 或 v1.12.4 配套脚本时无需替换。使用更早的「SPW 词岛 · 直播背景」滤镜时，请在更新插件后[同步更新 OBS 加载的脚本](../modules/island/obs/README.md#更新已加载的脚本)。只安装插件也能获得发送端优化，旧脚本仍按原方式接收。

更新时直接导入新的 `.spmod`，然后重启 SPW 加载配套的原生组件。插件配置分别保存在 `island.json`、`spw-lyrics.json` 与 `tag-workbench.json`，通常不需要清空。旧的独立标签工作台草稿不会自动迁移；建议先在旧插件中保存需要保留的文件改动。歌词缓存默认位于 `D:\SPW Lyrics`，D 盘不可写时回退 `%LOCALAPPDATA%`。
