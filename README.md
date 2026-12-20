# 厅幕 TV ｜ TingMu TV

**当前任务** [T10 联合交付开工单](docs/DOT-HONGGUO.md)。从 PR #29 的最新开发分支接续，H2 登录、H3 播放和连播并行开发，同一 APK 验收。旧版顺序与分支说明冲突时以本条为准。

**当前执行红果优先计划。** [开发顺序、验收与 DOT 指令](docs/HONGGUO-FIRST.md) 优先于下方旧版双站排期。基于 PR #29 的联网工程继续，允许同一开发者在独立分支连续负责 H1–H6。

打开电视，左右选择 **红果短剧** 或 **抖音短剧**，用手机扫码登录所选平台，在电视上看网页版短剧。

![双平台首页设计](design/home.png)

上图为第二阶段双站设计。当前已有联网测试包，红果真实登录、播放仍待验收。

- 两张卡片就是全部内容入口。扫码后进入[电视剧库与播放器](design/library.md)，内容和播放能力由对应官方网页提供。
- 必须通过对应平台官方扫码登录。登录仍有效时直接进入，退出或失效后重新扫码。两个平台分别确认。
- 网页广告屏蔽默认开启，可按平台关闭。实际覆盖范围以实测为准。

[遥控器流程](docs/product.md) · [视觉规范](design/spec.md) · [架构](docs/architecture.md) · [广告屏蔽](docs/ads.md) · [真机验收](docs/qa.md)

开发 BOT 先读 [AGENTS.md](AGENTS.md) 和 [任务依赖](docs/plan.md)，再到 [Issues](https://github.com/chenqi1000y/TingMuTV/issues) 认领。[里程碑](https://github.com/chenqi1000y/TingMuTV/milestones)

参考 [红果短剧 TV](https://github.com/aston314/hongguo-tv-releases) 的扫码登录体验，特别关注[二维码轮换](https://github.com/aston314/hongguo-tv-releases/issues/232)和[客户端无法识别](https://github.com/aston314/hongguo-tv-releases/issues/316)。不同系统和网页环境需分别验证。

[远程更新与后台接口约定](docs/update.md) · [T14 开发任务](https://github.com/chenqi1000y/TingMuTV/issues/14)
