# M3 C2　满仓撤离与连续两局

2026-12-27 · [#124](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/124) · [同一背包路线](../docs/architecture/raid-verification.md#65同一背包和同一条路线) · [个人结果规则](../docs/design/raid-outcomes.md)

## 怎样复跑

在 [modules](../modules/) 内运行。Windows 11、JDK 21.0.1、Gradle 8.14、NeoForge 21.1.265，已有依赖时可离线执行。

```powershell
.\gradlew.bat --offline admissionTest --tests '*Campaign*' --rerun
.\gradlew.bat --offline check jar
```

[试验入口](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/AdmissionStore.java)只用新建的 [v4 库](../modules/src/admission/resources/mceft/pmc-v4.sql)。原 A1 创建语句把同一条唯一约束单列为具名索引，v4 只在新空库中将它替换成活动参局唯一约束。v1、v2、v3 各自原入口仍保留，不升级已有数据库。两份临时整备档及实物沿用[搜包试验](raid-loot.md)。

## 两局怎样核账

| 时点 | 玩家与同一个背包 | 核对结果 |
| --- | --- | --- |
| 第一局 | 甲放包，乙发现 72% 电池，在甲之前拿走包 | 放下后包版本 2，乙拿到时为 3，甲的旧版本操作失败 |
| 乙在出口断线 | 3,000 毫秒进入东出口。12,999 毫秒还在场，下一次采样已到 13,500 毫秒 | 实际完成时刻冻结为 13,000 毫秒。重连读回同一结果。私仓仍一格全满，包版本 4，仍占背包槽。甲可继续行动 |
| 第一局未封场 | 甲也撤离，两人重连后进入另一场地，乙带原包入场后丢下 | 新场次和两个新参局，包版本 5 → 6。旧请求只能读取旧回执。甲在第二局仍需独立发现。第一局收尾不取消乙在第二局的订阅 |
| 第二局 | 甲拿走整个包，撤离后乙迷失。再重启 | 版本 7 → 8。四个角色结果，零个活动参局。两局历史各有一次带出记录，库里包和电池各一件。电池父级、格位、版本 1、电量 72% 均未变 |

场地采样与个人终态、经验、物品位置、装备版本、回执在同一写事务内完成。只允许服务端决定是否完成撤离。按参局查询结果，换请求号不会重复发物。每局分别核对入场、场内实物、留在尸体上的物品与已离场去向。历史不用于重建物品。

## 其他验证

- [连续两局与评价](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/CampaignTest.java)覆盖 199、200、201 经验与 419、420、421 秒的组合，只有两项均未达标才算匆匆逃离。试验场仍为 30 秒，东出口仍需 10 秒。恰好到点撤离成功，晚 1 毫秒且未完成则迷失。420 秒边界在规则层核对。结算前的经验由受信的试验事件提供，按事件去重，未设长期成长值。
- [失败和保护](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/CampaignFailureTest.java)用地图的物资标注，在安全箱预留格放入一件本局生成的带勾物品。正常生还保留勾，匆匆逃离、死亡和迷失保留物品并去勾。死亡后原包留在死亡坐标可独立搜取。迷失随身物锁定在不可访问的已结束参局，提前放下的物品仍在地面。删除一件带出记录的副本拒绝启动。
- [进程中断](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/CampaignCrashTest.java)在物品移动后、双人退出写完第一人、提交前和提交后通知前分别停子进程。前三次恢复到 12,999 毫秒且两人都未完成，最后一次恢复到 13,000 毫秒且两人均完成。已提交的 200 经验保持一笔。再次读取和重启不改变结果。
- 首次跨局订阅断言复现旧场回收误删新场监听。按监听实际绑定的场地批次清理后通过。全量 344 项通过，常规 271、独立服务 73，其中本项新增 11。普通 JAR 218 项，未带入试验服务、SQL 或个人配置。

本次无 Minecraft 客户端、真实服务端加载、正式包或联机实测。尸体使用地面位置，物资使用单一标注样例。任务埋藏、限额、回保邮件、玩家 SCAV、计划维护和正式经济另验。无客户端或服务端文件更新、重载及部署。
