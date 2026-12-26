# M3 A1 · 两份整备档共同建局

2026-12-26 · [开发单 #104](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/104) · [M3 清单 #103](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/103) · [多人存档决策](../docs/decisions/009-shared-storage.md)

**通过条件**为一次提交后有 1 个场次、2 份独立 PMC 参局、2 个随身根和 1 个共享地面根。提交前中断则两人都在整备。两种结果下背包和电池各只有一件。

## 复跑

使用 JDK 21，在仓库根目录运行。首次需要联网解析[工程依赖](../modules/build.gradle)，缓存完整后可加 `--offline`。测试自动生成临时目录，不需要游戏实例、世界、玩家存档或音频素材。

```powershell
Set-Location modules
.\gradlew.bat admissionTest --rerun
.\gradlew.bat check
```

只复测中断可以执行 `.\gradlew.bat admissionTest --tests "*AdmissionCrashTest" --rerun`。JUnit 报告位于 `modules/build/reports/tests/admissionTest/index.html`。中断测试依次启动三个独立 Java 子进程，主动以 73 退出，父进程校验退出码、重开数据库并做断言。该退出码只用于这个测试。

## 输入与归属

[测试夹具](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/AdmissionFixture.java)用原有检查点格式各写一份 `inventory.v1`。每份只有一个玩家、一个个人根、零参局，主仓都已放满。甲装备背包和安全箱，包内有 72% 电量的电池、水壶和装有陶珠的胸挂。乙空手。另测双方各带同型号背包，乙的电池为 31%。

- [导入](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/PreparationCopy.java)只读封存副本。A1 按原 ID 保留主仓，把装备槽分至持久装备根，旧版缺失的槽仅在副本中补齐。主仓和装备各从旧版本号起算。旧档没有带勾字段，夹具另传已知的带勾实例集合，空集合不会补勾。相同来源重导零新增，冲突时整批回滚。
- [建局服务](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/AdmissionStore.java)由可信宿主绑定连接。计划固定请求号、两人名单、装备版本、地图和时段。双方各自确认，队长提交。取消有持久记录，断线或换连接撤销待提交的确认。重启不复用临时准备状态，已入场者可凭新连接查询本人原结果。
- [事务](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/AdmissionLedger.java)复核资格和版本，将参局、地面、物品归属与请求结果一并提交。只改直接挂在装备槽的物品位置，清除携入子树的勾。位置和标记一起变化只加一次物品版本。主仓版本、留仓物品的勾和电池的直接父节点不变。本人在局内只收到自己的随身内容和回执。
- [数据库](../modules/src/admission/resources/mceft/admission-v1.sql)在本机使用独占连接、外键、WAL 和 FULL 同步。新建与重开分开调用。队列有界，满时立即返回 `QUEUE_FULL`，调用方保留原请求核对结果。单次试验结束关闭服务并排完已接受的操作。启动、导入及提交时全量核对小样本，遇到残缺参局、模板变化、孤儿、循环、重叠或越界则拒绝。

## 强制中断结果

先取消一次准备，保留已提交的取消记录。随后使用新的请求号建局，在下列位置强制停止进程。每次恢复先查原始行、完整性、外键和版本，再查双方视图和原请求结果。

| 停止位置 | 活动参局 | 物品总数 | 带勾数 | 恢复后的处理 |
| --- | ---: | ---: | ---: | --- |
| 第一人装备和参局写完 | 0 | 9 | 6 | 两人重新确认才可提交 |
| 整队写完，尚未提交 | 0 | 9 | 6 | 无新回执，双方装备未改变 |
| 已提交，回包前 | 2 | 9 | 2 | 两件留仓物品仍带勾，重试返回原参局 |

Windows x64、JDK 21.0.1、Gradle 8.14、Xerial SQLite JDBC 3.55.0.0，实读 SQLite 3.55.0。27 项 A1 测试连续复跑 5 轮通过，包含 15 次独立进程中断。另覆盖两队争同一成员、重发、同号异参、两队同图、队列积压、读写权限、非法副本和旧连接。详见[测试源码](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/)。

**范围限制**　`admission` 与 `admissionTest` 独立于运行模组。没有修改现有整备入口、真实存档和私用 JAR。A1 仅保留活动 PMC 的入场结果，场次和地面是数据库记录。尚未接入地图分配、出生、出口、客户端同步、场内换手、个人离场结算或 SCAV。进程中断不覆盖断电或坏盘。生产迁移、驱动分发、负载和[双人连续两局](../docs/architecture/raid-verification.md)需另验。
