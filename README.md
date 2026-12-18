# 厅幕 TV ｜ TingMu TV

**打开电视，接着看昨晚那一集。** 面向中文家庭的 Android TV 短剧与综艺聚合入口。只用方向、确认、返回六个键完成选片和回到原位。

![厅幕首页概念设计](design/home.png)

概念稿中的片名、海报、集数与进度均为虚构示例。目前是产品设计与任务仓库，尚无应用代码或安装包。

## 三条观看路径

|想看什么|第一版目标|验证任务|
|---|---|---|
|红果短剧网页版|从最近一集回到官方播放页，支持长目录选集|[T01](https://github.com/chenqi1000y/TingMuTV/issues/1)|
|抖音短剧网页版|以短剧合集为单位找剧，退出回到原卡片|[T02](https://github.com/chenqi1000y/TingMuTV/issues/2)|
|第三方综艺|首测芒果 TV，按季和期看正片，上下篇连在一起|[T03](https://github.com/chenqi1000y/TingMuTV/issues/3)|

三条路径均待真机验证。只打开首页不算播放成功。网页只能外开时写明「浏览器打开」，没有进度能力时只显示「最近打开」。

## 从这里开始

- 产品和设计看 [页面与遥控器流程](docs/product.md) · [美术与布局标注](design/spec.md)
- 工程看 [架构与来源契约](docs/architecture.md) · [设备验收](docs/qa.md)
- 开发 BOT 先读 [协作规则](AGENTS.md)，再看 [任务依赖](docs/plan.md) · [认领任务](https://github.com/chenqi1000y/TingMuTV/issues) · [里程碑](https://github.com/chenqi1000y/TingMuTV/milestones)

参考 [红果短剧 TV 发布仓库](https://github.com/aston314/hongguo-tv-releases) 的电视使用场景与版本反馈，重点覆盖长目录、恢复播放和焦点稳定性。厅幕独立设计，与各内容平台无隶属关系。

