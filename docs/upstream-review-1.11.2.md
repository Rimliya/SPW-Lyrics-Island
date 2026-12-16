# 1.11.2 上游审阅

从合并版 `6775e10` 对照 [SPW-Lyrics v4.3.0 的三笔提交](https://github.com/GaBoron/SPW-Lyrics/compare/d7b56ae...da92ccd)。[词岛](https://github.com/GaBoron/SPW-island/commit/2d0910f)与[标签工作台](https://github.com/univers629/SPW-Tag-Workbench/commit/50af8ec)的审阅终点未变。沿用 SPW 1.20.0、Workshop API dev24 和 Java 25。

- `94b9c8b` 修复时长比较。1.11.1 在时长缺失时产生 Integer，已知时长为 Long。比较这两类候选可触发 `ClassCastException`。统一使用 Long，覆盖未知时长位于首、中、尾的情况。
- `03e386b` 引入排序方向、箭头、保持展开的排序菜单和旧偏好读取。沿用合并版按可见区域检查候选、未知类型显示「待检查」、按来源及远端 ID 去重和筛选的逻辑。翻转方向只影响普通候选，置顶项不变。长列表反转时，Compose 默认跟随原来的首个可见候选，可能跳到列表末尾。仅在用户选择排序项时请求回到首行，异步补充候选时保留滚动位置。
- `da92ccd` 是独立插件版本与说明更新。合并包沿用自己的版本、插件 ID、播放入口和依赖，未引入独立插件构建文件。

回归测试见 `ManualCandidatePresentationTest` 和 `LyricsUiStateStoreTest`。重点复查同一排序项连续切换、同分稳定性、旧版排序值、重启后方向恢复以及手动搜索的候选置顶。
