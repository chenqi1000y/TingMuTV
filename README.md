# 厅幕 TV ｜ TingMu TV

打开电视，左右选择 **红果短剧** 或 **抖音短剧**，用手机扫码登录所选平台，在电视上看网页版短剧。

![双平台首页设计](design/home.png)

目前为 Android TV 产品设计与开发计划。图中为目标状态，尚无应用代码、安装包或真机验证结果。

- 两张卡片就是全部内容入口。扫码后进入[电视剧库与播放器](design/library.md)，内容和播放能力由对应官方网页提供。
- 必须通过对应平台官方扫码登录。登录仍有效时直接进入，退出或失效后重新扫码。两个平台分别确认。
- 网页广告屏蔽默认开启，可按平台关闭。实际覆盖范围以实测为准。

[遥控器流程](docs/product.md) · [视觉规范](design/spec.md) · [架构](docs/architecture.md) · [广告屏蔽](docs/ads.md) · [真机验收](docs/qa.md)

开发 BOT 先读 [AGENTS.md](AGENTS.md) 和 [任务依赖](docs/plan.md)，再到 [Issues](https://github.com/chenqi1000y/TingMuTV/issues) 认领。[里程碑](https://github.com/chenqi1000y/TingMuTV/milestones)

参考 [红果短剧 TV](https://github.com/aston314/hongguo-tv-releases) 的扫码登录体验，特别关注[二维码轮换](https://github.com/aston314/hongguo-tv-releases/issues/232)和[客户端无法识别](https://github.com/aston314/hongguo-tv-releases/issues/316)。不同系统和网页环境需分别验证。

[远程更新与后台接口约定](docs/update.md) · [T14 开发任务](https://github.com/chenqi1000y/TingMuTV/issues/14)
