# M3 C1　同局搜包和争用

2026-12-27 · [#122](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/122) · [同一背包路线](../docs/architecture/raid-verification.md#65同一背包和同一条路线) · [搜索规则](../docs/design/raid-loot.md)

## 复跑

Windows 11、JDK 21.0.1、Gradle 8.14。在 [modules](../modules/) 中用已有离线依赖运行。首次获取依赖时去掉 `--offline`。

```powershell
.\gradlew.bat --offline admissionTest --tests '*Loot*' --rerun
.\gradlew.bat --offline check jar
```

[建局](raid-admission.md)的两份合成整备档经[场地服务](raid-fields.md)确认后才进入同一场。两人私仓各占满一格。甲的包和电池 ID 尾值分别为 12、13，电量 72%。另有水壶、胸挂、胸挂内物品和安全箱。只用临时目录中的 [v3 试验库](../modules/src/admission/resources/mceft/loot-v3.sql)。不同版本的打开入口互相拒绝，未升级运行存档。

## 核对结果

| 试验 | 必须保持的结果 |
| --- | --- |
| 首次打开，1,999 毫秒取消 | 乙看不到包内物品。第二次完整启动后，完成一件才看到一件。甲、乙能同时打开，同一人的重复打开不重置计时 |
| 发现电池，失联或走出范围 | 只恢复已完成的电池。未完成的单件重新计时。走出去再立即回来、关门、场地失去核验、换连接也不能接着跑旧计时 |
| 不搜就拿包，重启 | 乙只看到包本身。搜完第一层得到电池、水壶、胸挂。再单独搜胸挂才看到里面的物品。猜测隐藏物 ID 与不存在的 ID 都拿不到数据 |
| 两个顺序及两个线程同时拿包 | 只有一方成功。包版本从入场时的 1 到落地的 2 再到拾取的 3。地面版本 0 → 1 → 2。电池版本维持 1，仍以包为父，电量 72%。所有根合计九个实例 |
| 拾取后再放下，重放旧请求 | 同一人、同一请求和参数只返回旧回执。改参数、冒用请求、新请求带旧版本均失败。跨场同坐标、死亡、超距、关门、占槽、移动安全箱和单独猜测子项均失败 |
| 子进程在改父位置后、事务提交前、提交后回包前分别立即终止 | 已提交的 3,100 毫秒场地时钟仍在。前两次拾取回滚，最后一次只读回已落盘的结果。再次重启仍只有一份物品。删掉一条移动记录的损坏副本拒绝启动 |

合计 333 项通过，其中常规 271、建局和场地等 62。新增 16 项见[搜索](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/LootSearchTest.java)、[争用](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/LootRaceTest.java)和[强制停进程](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/LootCrashTest.java)。常规 JAR 核对 218 个条目，未带入试验服务、SQL 或私人配置。

## 样本和本服取舍

- [预研 24](../docs/research/24-raid-loot.md#搜索耗时和中断)给出 2,000 毫秒首次启动，逐件随机 1、2 秒，注意力每级加 2%，角色装备根再加搜索每级 1%，上限各 50 级。服务端按百分比折算后截取整毫秒。地面背包按地面处理。支持幸运和并行资格，未接长期养成时按普通零级。用例固定随机流核对边界。
- 维护者提供的本地样本中，D 14813–14816 对应设置对象 47383（摘要前缀 `c68027404aa9`）偏移 2500 的物资射线 1.30、门 1.00、后移 0.15、玩家 5.00。S 235811、269471 读取射线与后移参数。1.30 是客户端交互量，不能据此断言官方服务器也按同一半径校验。
- [试验实现](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/Loot.java)用两点距离 1.30 格和仓库门平面近似，未把后移量叠加为额外拾取范围。遮挡只验本场地的门。按实例 ID 稳定选择同层下一件。同根整体移动时保守地停止受影响的搜索。仍可见且仍在同一父容器的已知子项继续可见。
- [写入](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/LootStore.java)只放行试验背包和胸挂直接换手。试验模板无丢弃配额。装备移动、两根版本、位置和回执同事务。每个落地位置来自服务端角色。搜索完成与场地时钟同事务，未完成计时仅在当前连接有效。每次写入换手和重开时完整审计，尚未做大库性能验收。

本次只验证服务端。未启动 Minecraft、未加载正式包或部署。单件移动、限额与销毁、真实视线和输入、音效、普通玩家投递、结算与第二局分别跟踪。无需替换客户端或服务端文件。
