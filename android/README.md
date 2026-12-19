# 厅幕 TV · Android TV 工程

|变体|安装标识|当前用途|
|---|---|---|
|onlineDebug|`tv.tingmu.app.debug`|联网调试；Leanback 入口为 `tv.tingmu.shell.online.OnlineActivity`。|
|onlineRelease|`tv.tingmu.app`|同一联网代码；未注入项目方签名，不是发行包。|
|offlineDebug|`tv.tingmu.offlinedemo`|PR #26 的离线演示，明确移除 INTERNET；没有 offlineRelease。|

联网包版本 0.2.0 (1)，minSdk 23 / targetSdk 34。在线包按卡片后通过 HTTPS HEAD 检查所选平台固定入口，无跳转、不读网页、不显示二维码、不接收凭据。结果仅代表站点的网络响应，不证明官方认证或可播放。冷启动仍锁定；在同一个 `GuardedViewer` 接好经过实测的官方登录适配器之前，不能观看。HTTP 跳转、服务器拒绝、断网分别显示，不以桌面探测代替电视验证。调试包和正式包包名不同，互不覆盖安装。

进入任一平台后，可以按「检查站点隔离」。仅用未挂载、禁止加载网络的空白 WebView 检查该平台的独立配置，检查完成立即销毁 WebView。该检查无需联网，也不会加载官网、处理账号或解锁观看。旧版 WebView 不支持独立配置时，不会借用默认配置。

## 保留的离线演示

- 启动器进入标明「离线演示」的双卡首页。只有红果、抖音两个内容入口，冷启动时均锁定。应用只记忆固定平台 ID；从页面返回恢复原卡，离开前台清除临时状态，不恢复登录。
- 扫码页只展示未接官方网页的占位内容。「刷新」仅触发两秒本地反馈，不是官方登录。返回、换站或离开前台使旧反馈失效。首页和设置通过同一个默认锁定的观看守卫管理状态；未注册官方适配器，没有可打开的播放页面或外部观看入口。
- 「设置 → 平台设置」按平台保存两个广告开关；开启只表示偏好已开启，没有已验证规则，不会宣称或执行实际拦截。没有官方退出或独立站点数据存储适配器，退出显示未确认并保持本站锁定，不声称清除了账号数据，也不改变另一站设置。
- 「设置 → 应用更新」显示「更新服务尚未配置」。离线构建不检查后台、不下载、不调用系统安装。返回上层设置恢复到原按钮。
- debug 清单显式移除 INTERNET；未启用真实扫码、WebView、播放、会话或站点配置存储，也不保存账号或凭据。

## 构建与测试

按 [Dot 开发与交付手册](../docs/dot.md) 先完成可做的代码和源码级验证，再从干净且已审计的候选提交构建、验签和安装。缺 APK 不阻塞已满足依赖的源码开发，也不能用源码验证代替截图、安装、平台授权或电视验收。

使用已有授权的免费 Android SDK（平台 35、Build Tools 34.0.0）、JDK 17 和 Gradle 8.9。版本依据：[AGP 8.7 兼容表](https://developer.android.com/build/releases/agp-8-7-0-release-notes)、[Compose/Kotlin 对照表](https://developer.android.com/jetpack/androidx/releases/compose-kotlin)。设置 `ANDROID_HOME` 指向 SDK：

```sh
cd android
./gradlew :app:testOnlineDebugUnitTest :app:assembleOnlineDebug
./gradlew :app:testOfflineDebugUnitTest :app:assembleOfflineDebug
./gradlew :app:connectedOnlineDebugAndroidTest  # 在已选定的 Android TV 设备运行联网入口测试
python -m pytest -q tests            # 源清单契约，不代替合并清单或真机检查
```

联网测试包输出：`app/build/outputs/apk/online/debug/app-online-debug.apk`。离线对照包输出：`app/build/outputs/apk/offline/debug/app-offline-debug.apk`。用 SDK 自带的 `apkanalyzer manifest permissions <APK>` 核查联网包有 INTERNET、离线包没有。不要将调试包或签名文件提交到仓库。

若只需复跑状态回归，不需要 Android SDK。将 `JUNIT_JAR`、`HAMCREST_JAR` 指向本机的 JUnit 4.13.2、Hamcrest Core 1.3，在 `android/` 下用 Kotlin/JVM 1.9.23 编译本工程**同一份**源码：

```sh
OUT=$(mktemp -d)
kotlinc -jvm-target 17 -cp "$JUNIT_JAR:$HAMCREST_JAR" -include-runtime \
  app/src/main/kotlin/tv/tingmu/shell/PlatformId.kt \
  app/src/offline/kotlin/tv/tingmu/shell/DemoShell.kt \
  app/src/testOffline/kotlin/tv/tingmu/shell/DemoShellTest.kt -d "$OUT/model.jar"
java -cp "$OUT/model.jar:$JUNIT_JAR:$HAMCREST_JAR" org.junit.runner.JUnitCore tv.tingmu.shell.DemoShellTest
```

## 电视复测步骤（待实测）

1. 从系统 TV 启动器打开「厅幕 TV · 演示」。清除测试偏好后默认聚焦红果，左右两站均为「已锁定」。右移到抖音，上到设置，再下移应回到抖音原卡。
2. 确认进入任一站扫码占位页，选「刷新」后在两秒内按返回。应回到原卡；改选另一站或切后台再回后，旧回调不应改变状态。停留让反馈走完也不得解锁，全程无内容首帧或声音。
3. 从右卡进入「设置 → 平台设置」，关掉抖音广告开关，确认红果开关未变化。检查未配置规则不会显示拦截成功；按「退出登录」应看到未确认且仍锁定。返回应先聚焦设置页的「平台设置」，再回原卡；重启后仅保留上次卡片和开关偏好。
4. 进入「设置 → 应用更新」，应只显示「更新服务尚未配置」和「返回设置」。使用返回按钮或遥控器返回键均应回到设置的「应用更新」按钮，不弹出安装确认。
5. 仪器测试源码见 `HomeNavigationDeviceTest.kt`、`TvComponentsTest.kt` 和 `TvEntryTest.kt`。只有在设备上执行后才能登记结果。记录型号、系统、分辨率、按键、焦点截图及实际 APK 检查项。这套离线步骤不能证明正式扫码、播放、过滤或远程更新可用。

## 历史记录：T04 原始任务（2026-12-19，UTC+8）

下面的结果只对应 T04 初始工程，不可作为本集成候选的测试或验收证据。

|检查|实测结果|
|---|---|
|修改范围|仅 `android/`：TV 工程和离线 debug、共享 ID、状态/清单/设备入口测试。本批无数据库及外部服务，SQLite 不适用。|
|模型|Dot 云端，JDK 17、Kotlin/JVM 1.9.23 编译工程模型和 JUnit 4.13.2 测试：`OK (6 tests)`。覆盖冷启、双向隔离、取消重试、切走再切回、同站替换、退后台与重建后的旧回调。|
|源清单|`pytest -q tests`：`3 passed`。覆盖移除 INTERNET、TV 无触屏要求、横屏 TV 启动入口无深链。不是 APK 合并清单结果。|
|依赖合并后的 debug 清单|实际单跑 `:app:processDebugMainManifest`：`BUILD SUCCESSFUL in 19s`，3 个任务执行。解析生成的 XML：没有 INTERNET；唯一 uses-permission 是包内签名级 DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION。AndroidX 的初始化 provider 和 ProfileInstallReceiver 也存在。移除 INTERNET 的指令产生“依赖未声明它”的预期警告。此结果不是已打包 APK 的检查。|
|内部检查修订|前台退出时的重置从 onStop 提前到 onPause；debug 清单显式移除 INTERNET，避免仅凭源码未主动请求就假定依赖合并后仍无网络权限。|
|Android 构建|已尝试 Gradle 8.9 的 `:app:testDebugUnitTest :app:assembleDebug`。首轮 AGP 8.7.3 插件解析失败。改用云端配置的代理、可写的用户缓存后，官方 Google Maven/Maven Central 依赖解析及工程配置已过；最终任务依赖检查报 `SDK location not found`（`BUILD FAILED in 13s`）。云端无已配置的 Android SDK，未代为接受新许可。|
|遗留/回退|未验证整包编译、安装、APK 内权限、TV 按键/截图或真机；未签发 APK。需在有依赖与已授权 SDK 的 Dot 云端复跑上面三条命令。保持草稿。当前先做符合依赖的后继源码；整包和设备缺口仍阻塞相应的验收和发布。回退此任务的独立提交即可移除整个离线工程。|
