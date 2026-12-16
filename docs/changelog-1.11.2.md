## SPW Lyrics Island v1.11.2-BASS-GPU

适用于 Windows x64、Salt Player for Windows 1.20.0、Workshop API dev24 和 Java 25。SPW 1.19 / dev23 请继续使用 [v1.10.2](https://github.com/Rimliya/SPW-Lyrics-Island/releases/tag/v1.10.2-BASS-GPU)。

### 手动搜索歌词

- 修复了按「时长」排序时，部分结果缺少时长可能导致列表出错的问题。升序时未知时长排在已知时长前面，降序时排在后面。
- 在搜索结果右上角点击「排序」，再次点击已选项即可切换升序 ↑ 和降序 ↓。列表会回到顶部，菜单保持展开，点击外部即可收起。切换到「匹配度」默认从高到低，其他选项默认升序。
- 重启后会记住排序项和方向。从旧版升级时沿用原有排序项。「当前应用」和「自动搜索」仍依次置顶，相同的结果只显示一次。歌词类型筛选仍适用于置顶项。

### 更新方式

先保存草稿，在 SPW 的「创意工坊 / 插件管理」中导入 `spw-lyrics-island-1.11.2-BASS-GPU.spmod`。已有合并版通常无需清空配置，只保留一个版本启用。
