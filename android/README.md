# T04 · Android TV 离线演示

这是 [#4](https://github.com/chenqi1000y/TingMuTV/issues/4) 的工程入口，不是可观看短剧的应用。唯一变体是 debug，包名 `tv.tingmu.offlinedemo`，无 release 产物。正式扫码、网页、播放、广告与更新均未接入。双卡的正式视觉和导航留给 T05/T06。

- `app/src/main`：仅两个稳定 ID（`hongguo`、`douyin`）与 TV 设备声明。
- `app/src/debug`：Compose for TV 演示界面与纯 Kotlin 状态机，冷启动双锁定。每一次模拟操作产生绑定平台且不复用的内存令牌；返回或切换取消等待。重复、跨站、过时的完成信号无效。离开前台（`onPause`）清空两站状态，进程重建不恢复状态。
- 「演示完成」仅表示本机两秒计时结束，不是官方登录成功。任何状态都禁止打开观看内容。debug Manifest 显式移除 INTERNET；未引入播放器、WebView、二维码或会话存储。

## 构建与测试

使用已有授权的免费 Android SDK（平台 35、Build Tools 34.0.0）、JDK 17 和 Gradle 8.9。版本依据：[AGP 8.7 兼容表](https://developer.android.com/build/releases/agp-8-7-0-release-notes)、[Compose/Kotlin 对照表](https://developer.android.com/jetpack/androidx/releases/compose-kotlin)。设置 `ANDROID_HOME` 指向 SDK：

```sh
cd android
gradle :app:testDebugUnitTest :app:assembleDebug
gradle :app:connectedDebugAndroidTest  # 已连接的 Android TV 设备
python -m pytest -q tests            # 源清单契约，不代替合并清单或真机检查
```

成功打包后的目标：`app/build/outputs/apk/debug/app-debug.apk`。用 SDK 自带的 `apkanalyzer manifest permissions <APK>` 核查最终权限中没有 INTERNET。不要将调试包或签名文件提交到仓库。

若只需复跑状态回归，不需要 Android SDK。将 `JUNIT_JAR`、`HAMCREST_JAR` 指向本机的 JUnit 4.13.2、Hamcrest Core 1.3，在 `android/` 下用 Kotlin/JVM 1.9.23 编译本工程**同一份**源码：

```sh
OUT=$(mktemp -d)
kotlinc -jvm-target 17 -cp "$JUNIT_JAR:$HAMCREST_JAR" -include-runtime \
  app/src/main/kotlin/tv/tingmu/shell/PlatformId.kt \
  app/src/debug/kotlin/tv/tingmu/shell/DemoShell.kt \
  app/src/testDebug/kotlin/tv/tingmu/shell/DemoShellTest.kt -d "$OUT/model.jar"
java -cp "$OUT/model.jar:$JUNIT_JAR:$HAMCREST_JAR" org.junit.runner.JUnitCore tv.tingmu.shell.DemoShellTest
```

## 电视复测步骤（待实测）

1. 从系统 TV 启动器开「厅幕 TV · 演示」；默认红果，左右两站均为「已锁定」。
2. 在红果按确认，等待两秒前按返回；旧回调不得改变锁定状态。再试一次，在等待中按右切到抖音；两站均锁定。
3. 抖音确认后停留两秒；仅抖音变为「演示完成 · 仍锁定」，全程无内容首帧和声音。
4. 切后台再回，或强停后冷启，两站都应锁定。记录设备型号、系统、按键、焦点前后截图和最终合并清单，再决定是否验收。不能用这组步骤证明正式扫码或播放可用。

## 本次开发日志 · 2026-12-19（UTC+8）

|检查|实测结果|
|---|---|
|修改范围|仅 `android/`：TV 工程和离线 debug、共享 ID、状态/清单/设备入口测试。本批无数据库及外部服务，SQLite 不适用。|
|模型|Dot 云端，JDK 17、Kotlin/JVM 1.9.23 编译工程模型和 JUnit 4.13.2 测试：`OK (6 tests)`。覆盖冷启、双向隔离、取消重试、切走再切回、同站替换、退后台与重建后的旧回调。|
|源清单|`pytest -q tests`：`3 passed`。覆盖移除 INTERNET、TV 无触屏要求、横屏 TV 启动入口无深链。不是 APK 合并清单结果。|
|依赖合并后的 debug 清单|实际单跑 `:app:processDebugMainManifest`：`BUILD SUCCESSFUL in 19s`，3 个任务执行。解析生成的 XML：没有 INTERNET；唯一 uses-permission 是包内签名级 DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION。AndroidX 的初始化 provider 和 ProfileInstallReceiver 也存在。移除 INTERNET 的指令产生“依赖未声明它”的预期警告。此结果不是已打包 APK 的检查。|
|内部检查修订|前台退出时的重置从 onStop 提前到 onPause；debug 清单显式移除 INTERNET，避免仅凭源码未主动请求就假定依赖合并后仍无网络权限。|
|Android 构建|已尝试 Gradle 8.9 的 `:app:testDebugUnitTest :app:assembleDebug`。首轮 AGP 8.7.3 插件解析失败。改用云端配置的代理、可写的用户缓存后，官方 Google Maven/Maven Central 依赖解析及工程配置已过；最终任务依赖检查报 `SDK location not found`（`BUILD FAILED in 13s`）。云端无已配置的 Android SDK，未代为接受新许可。|
|遗留/回退|未验证整包编译、安装、APK 内权限、TV 按键/截图或真机；未签发 APK。需在有依赖与已授权 SDK 的 Dot 云端复跑上面三条命令。保持草稿，不能据此放行 T04 后继。回退此任务的独立提交即可移除整个离线工程。|
