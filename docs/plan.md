# 开发顺序

**当前任务** [T10 联合交付开工单](DOT-HONGGUO.md)。从 PR #29 的最新开发分支接续，H2 登录、H3 播放和连播并行开发，同一 APK 验收。旧版顺序与分支说明冲突时以本条为准。

**当前执行红果优先计划。** [开发顺序、验收与 DOT 指令](HONGGUO-FIRST.md) 优先于下方旧版双站排期。基于 PR #29 的联网工程继续，允许同一开发者在独立分支连续负责 H1–H6。

T01、T02、T04 可以同时开始。M0 先用真机验证网页能力，M1 使用标明演示的离线页面，M2 才接真实观看流程。任务编号沿用原仓库，以本版内容为准。

## M0 · 网页实测

### [T01 红果网页版实测](https://github.com/chenqi1000y/TingMuTV/issues/1)

依赖 无。核实官方扫码登录入口和适用客户端，区分下载码与登录码。验证换码、授权成功、退出、两部剧各两集，提交 docs/evidence/hongguo.md。

### [T02 抖音短剧网页版实测](https://github.com/chenqi1000y/TingMuTV/issues/2)

依赖 无。验证官方扫码确认及失效、直接到短剧专区、合集选集和全屏返回。提交 docs/evidence/douyin.md。

### [T03 扫码登录可行性与失败验证](https://github.com/chenqi1000y/TingMuTV/issues/3)

依赖 T01、T02。比较两个平台的官方登录状态、扫码过期、拒绝、取消和撤销。提交 docs/evidence/login.md。无法可靠判断登录时阻塞对应接入。

## M1 · 客厅原型

### [T04 工程与双平台状态模型](https://github.com/chenqi1000y/TingMuTV/issues/4)

依赖 无。建立 Android TV 工程及离线模拟，限定两个平台。测试冷启动锁定、状态隔离、异步失效与切换。

### [T05 双卡视觉与焦点组件](https://github.com/chenqi1000y/TingMuTV/issues/5)

依赖 T04。按 design/spec.md 实现双卡、设置、登录面板外框和错误态，提供 720p、1080p 截图。

### [T06 首页与平台切换](https://github.com/chenqi1000y/TingMuTV/issues/6)

依赖 T05。实现两张卡和原位返回，登录状态未知时要求扫码，切换后不残留上个平台声音。

### [T07 强制扫码观看流程](https://github.com/chenqi1000y/TingMuTV/issues/7)

依赖 T04、T05。统一守卫所有观看入口，覆盖重启、深链、登录撤销、切集与页面恢复。未确认前保持锁定，无游客播放。

### [T08 设置与退出登录](https://github.com/chenqi1000y/TingMuTV/issues/8)

依赖 T05、T07。按平台管理退出、清理站点数据与广告开关。单站退出不影响另一站，清理后回到锁定。

## M2 · 双平台联调与广告屏蔽

### [T09 内嵌网页与遥控器](https://github.com/chenqi1000y/TingMuTV/issues/9)

依赖 T04、T05、T07。接管网页全屏、返回和生命周期。未登录只展示官方登录流程，无法隔离时阻塞，禁用外开播放。

### [T10 红果扫码与短剧联调](https://github.com/chenqi1000y/TingMuTV/issues/10)

依赖 T01、T03、T06、T07、T08、T09。接通官方扫码到红果看剧，验证目录、连续两集、撤销登录后停播。

### [T11 抖音扫码与短剧联调](https://github.com/chenqi1000y/TingMuTV/issues/11)

依赖 T02、T03、T06、T07、T08、T09。接通抖音官方扫码到短剧合集，不落到综合推荐流。验证两集及退出重进。

### [T12 双平台广告屏蔽](https://github.com/chenqi1000y/TingMuTV/issues/12)

依赖 T09，随 T10、T11 联调。按 docs/ads.md 实现默认开启、单站关闭与规则回退。交付开关对照、误拦回归及未覆盖类型。

### [T14 远程检查更新与 Android 安装确认](https://github.com/chenqi1000y/TingMuTV/issues/14)

依赖 T04、T08。按 [更新契约](update.md) 开发，先模拟响应，再接项目方后台。未经实测不可声明支持在线升级。

## M3 · 真机公测

### [T13 双平台真机验收](https://github.com/chenqi1000y/TingMuTV/issues/13)

依赖 T10、T11、T12、T14。执行 docs/qa.md，附设备报告与广告对照。未扫码可播放、登录误拦或平台串号均阻断发布。
