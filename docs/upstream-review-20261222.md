# 1.12.1-test.1 上游审阅

2026-12-22 从合并版 `29b05a8` 和[上一轮审阅](upstream-review-20261220.md)继续核对三个上游的默认分支。目标仍为 Windows x64、SPW 1.20.0、Workshop API dev24 和 Java 25。

| 上游 | 本次审阅 | 合并版处理 |
| --- | --- | --- |
| [SPW-island 3.1.0](https://github.com/GaBoron/SPW-island/compare/0accf93...dceb93a) | `0accf93` → `dceb93a`，15 个提交 | 选入 [`4849adf`](https://github.com/GaBoron/SPW-island/commit/4849adfcbd7930d7f6d3c6c2185754815320986b) 的队列窗口修复，补充宿主依赖检查 |
| [SPW-Lyrics 4.5.0](https://github.com/GaBoron/SPW-Lyrics/compare/4411b46...bc5adb7) | `4411b46` → `bc5adb7`，8 个提交 | 保留[4.4.0 的选入范围](upstream-review-20261219.md) |
| [SPW-Tag-Workbench](https://github.com/univers629/SPW-Tag-Workbench/commit/50af8ec) | `50af8ec` | 无新增提交 |

## 播放队列

以前首次打开队列时，原生窗口可能需要扩大或平移才能容纳列表。现在开启「控制播放队列」后，合并版按完全展开的布局预留画布，计算时考虑工作区、歌词位置、锚点和最大宽度。仅保留最近一组布局的计算结果。实际绘制、点击和悬停仍使用当前可见的区域。关闭功能后，超出原有回收阈值的画布在布局稳定后缩小。

`IslandCanvasCapacityTest` 覆盖首次展开、反向收起、再次展开、负坐标工作区、靠边摆放、不同歌词高度、设置变更和延迟回收。原有的队列读取、选曲、滚动和外部播放身份检查保持不变。独立 Spout 输出沿用收起状态的歌词面板。

## 其余改动

- 两个上游新增自愿开启的遥测。本次未引入遥测服务、设备信息探测、上传地址、数据存储和同意弹窗。合并版保留既有的本地日志、手动导出及在线搜词行为。
- 词岛 `33a5808` 处理宿主运行库重复打包。合并版已有相应的 Gradle 排除规则，补充对 JNA、Kotlin 标准库和协程核心库的成品检查。保留合并版使用的 Kotlin 序列化库。
- 沿用合并版的 Windows 构建、测试包和正式标签流程。没有引入独立插件的预览工作流、版本号或发布设置。
