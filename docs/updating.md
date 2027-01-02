# 同步上游与发版

## 同步三个上游

合并版在 fork subtree 上选择性移植补丁。先核对 [1.13.1 测试版审阅记录](upstream-review-20270102.md)中的审阅终点和实际选入范围，再从当前定制分支建立备份和工作分支。下面的脚本仅同步 fork 快照，GaBoron 上游的改动仍需单独审阅和适配。

历史记录可查阅 [1.13.0](upstream-review-20261230.md)、[1.12.2](upstream-review-20261225.md)、[1.12.1](upstream-review-20261222.md)、[1.12.0-test.2](upstream-review-20261220.md)、[1.12.0-test.1](upstream-review-20261219.md)、[1.11.2](upstream-review-1.11.2.md)、[1.11.0-test.3](upstream-review-20261216.md) 和 [1.10.0](upstream-review-20261110.md)。

```powershell
./scripts/sync-upstreams.ps1
```

脚本分别执行：

```powershell
git subtree pull --prefix modules/island https://github.com/Rimliya/SPW-island.git feat/font-slimming --squash
git subtree pull --prefix modules/lyrics https://github.com/Rimliya/SPW-Lyrics.git feat/combined-workbench-entry --squash
git subtree pull --prefix modules/tag-workbench https://github.com/Rimliya/SPW-Tag-Workbench.git feat/upstream-v1.4.0-embedded --squash
```

如果只想同步其中一个，可直接运行对应命令。冲突通常出现在上游重命名资源或增加依赖时：

- 新业务类留在 `modules/*`，不要复制到合并层；
- 新依赖加入根 `build.gradle.kts`；
- 新设置页仍由 `preference_config.json` 自动合并；
- 若上游新增 Extension，合并适配器需要新增对应转发方法；
- 若上游新增原生文件或资源，更新根 `processResources` 和 `sourceArchive`。
- 若 Tag Workbench 升级，先同步其上游到 fork，再同步 `feat/embedded-workbench`；保留 `EmbeddedWorkbench.kt` 的解除 Hook 适配。

同步后更新 `README.md` 的“来源版本”表，并运行：

```powershell
./gradlew --no-daemon --stacktrace test combinedChecks plugin spoutChecks spoutLifecycle
./scripts/verify-spmod.ps1
```

词岛原生引擎和 Kotlin 必须一起构建。升级 Skiko 时，核对 `native/engine/Skiko.cpp` 绑定的 JNI 方法和 `_ptr` 字段。测试包使用根项目的 Windows x64 构建。若目录里保留了多个版本，向 `verify-spmod.ps1` 明确传入 `-Path`。

可在已解锁的 Windows 桌面运行以下硬件检查。`blur`、`overlay` 和 `picker` 会创建临时测试窗口，字体选择结果只在测试进程内核对。

```powershell
foreach ($check in 'glyphs', 'flow', 'blur', 'overlay', 'picker') {
    ./gradlew islandDesktopChecks "-PislandCheck=$check"
    if ($LASTEXITCODE) { throw "检查未通过 $check" }
}
```

## 发版

1. 修改 `gradle.properties` 的 `version`；
2. 提交并推送 `main`，等待 CI 的 artifact 构建通过；
3. 创建与版本完全对应的 tag，例如版本为 `1.1.0-combined.1` 时：

```powershell
git tag v1.1.0-combined.1
git push origin v1.1.0-combined.1
```

tag 推送会触发 `.github/workflows/build.yml`，并自动创建 Release。正式标签 `vX.Y.Z-BASS-GPU` 对应的 `docs/changelog-X.Y.Z.md` 存在时，工作流会把它用作发布说明。Release 包含一个 `.spmod` 和一个源码 zip；workflow 会拒绝 tag 与 `gradle.properties` 不一致的发布。
