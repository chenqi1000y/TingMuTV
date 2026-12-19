# PR #26 本地复核

审查目标为 [草稿 #26](https://github.com/chenqi1000y/TingMuTV/pull/26) 的 0fc63e3114221a34be90bddbf1c22121affb773c，Git 树 59895d9489f69796630a2fcb6d39a9c266907e22。main 在核查时为 1ff1310。审查范围不含 DOT 云端的 T12，无法将另一棵树的 97 项结果归于本 PR。

## 结论

只适合按离线演示审查。暂缓将它作为成品合入或发布。合并不会自动接入平台。工程不具备从启动到真实短剧首帧的可达路径。

## 按影响排序的发现

|影响|证据（相对 android/）|建议验证标准|
|---|---|---|
|阻断观看|app/src/debug/AndroidManifest.xml 第 4 行移除联网权限。debug 的 MainActivity.kt 第 67–78 行只展示不支持和重试占位。viewer/GuardedViewer.kt 第 16–17 行默认拒绝页面且不创建承载实例|新增独立联网构建。两站各自以真机扫码、切集和撤销测试为证据，不取消现有离线限制|
|阻断发布|app/build.gradle.kts 第 11、28、31–32 行使用离线包名、禁用 release，Compose 依赖限 debug，入口 Activity 也在 debug|独立产品变体有合适的入口、权限、依赖、签名和升级身份，目标 release 可实际构建、验签、覆盖安装|
|账号与播放生命周期尚未接通|debug 的 OfflineEntry.kt 第 22–26 行停止回调为空，退出和清理固定报告失败|接真实站点适配器，测后台停声、账号退出、单站清理和跨站隔离|
|缺少实际剧库|debug 的 MainActivity.kt 只分发双卡、设置、登录和退出，ui/TvHome.kt 第 159 行起使用几何场景。最新 HTML 和九张截图在本机，未出现在 PR 文件树|对照附件实现两站原生推荐、检索、详情、记录、播放器和遥控器恢复|
|广告与升级未生效|远端缺 T12。MainActivity.kt 第 62–63 行默认更新协调器无网络及安装端口，操作回调为空|实测过滤开关及防误拦，先以测试后台完成有新版、校验、取消及安装流程|
|回归证据有限|tests/test_offline_manifest.py 检查源码清单，包括必须移除联网权限。无 Wrapper、无本 PR 远端 CI 结果，设备测试文件存在不等于已执行|保留离线测试，为联网产品单独做权限、UI、播放和升级验收，CI 每次留存产物与摘要|

## 本地复建条件

从该提交单独导出 android/，未改业务代码。Windows、JDK 21、Gradle 8.14.3、Android SDK Platform 35，本机已有 Build Tools 34.0.0 和 35.0.0。先执行 python -m pytest -q tests。默认 512 MiB 堆在 mergeExtDexDebug 时失败。重试命令如下，工作目录为 android/，Gradle 使用本机已有的可执行文件。

```powershell
$env:ANDROID_HOME='E:\AndroidSdk'
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
gradle.bat '-Dorg.gradle.jvmargs=-Xmx2304m -XX:MaxMetaspaceSize=640m -Dfile.encoding=UTF-8' '-Pkotlin.compiler.execution.strategy=in-process' --max-workers=2 --no-daemon :app:assembleDebug :app:testDebugUnitTest --console plain
```

ADB 未发现实体设备。首个临时模拟器因空间不足启动失败，后改用另一磁盘完成下述模拟器检查。开发机路径只适用于本次本地复核。

## APK 和测试复核结果

- assembleDebug 独立重跑 BUILD SUCCESSFUL。APK 大小 6,780,169 字节，SHA-256 为 C577F0836C4BB4D2896B55A37191194E3E95B30C412B94C2736A83D830A82189。
- apksigner verify 确认 Android Debug v1、v2 签名通过。aapt 显示 tv.tingmu.offlinedemo、0.1-demo、minSdk 23、targetSdk 34、Leanback 启动 Activity，无 INTERNET 权限。
- Gradle testDebugUnitTest 在启动测试进程时报 ClassNotFoundException: worker.org.gradle.process.internal.worker.GradleWorkerMain。改用 JUnitCore 4.13.2 直接对编译好的 debugUnitTest 全部 *Test.class 执行，85 项通过。pytest 清单契约 3 项通过，合计 88 项。Gradle 测试任务本身尚未通过，远端 CI 仍应复核。

## 模拟器运行证据

在 Android 15 Google APIs x86_64 通用镜像、1920×1080 横屏配置上，启动完成后 adb install 成功，显式启动 MainActivity 返回 Status: ok。没有验证电视桌面入口和实体遥控器。

冷启动首次发右键后读到的当前平台仍为红果，确认进入红果占位页。返回后第二次右键切至抖音，确认进入抖音占位页。两站均无登录码，广告屏蔽显示暂不可用。首键异常需在 TV 镜像及实体设备上复核初次焦点与输入模式，暂不能认定为所有电视的缺陷。未运行完整 androidTest。截图见 local-review-26/。
