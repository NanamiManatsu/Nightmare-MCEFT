# M3 C26 · 玩家在线时专服中断

2026-12-27 · [试验 #177](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/177) · [缺失身体 #178](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/178) · [常规交接 C7](raid-player-boundary.md) · [主项目边界 #134](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/134)

## 复现与处理

原有正常断线先移除在线玩家，再在战局中补回代理。中断退出会跳过第二步。实测读秒到 5000 毫秒时，在原版全量存盘后中断专服。第一次重启时场地记录仍为存活，主世界两份档案也正确，但现场缺少这个参局的代理，完整核验拒绝开放场地。开启新会话无法解决这个问题。

[人物交接](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PlayerBoundary.java)完成时，将受控参局编号、维度、批次和战局编号随**本场已有的持久哨兵**一起保存。正常断线和交还时更新或移除标记。没有把战局物品、位置或控制标记写入主世界玩家档。专用试验场用固定哨兵，正式地图的持久记录位置仍需另行设计。

[场地恢复](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TrialGround.java)只在冷启动时使用。数据库保管战局进度与结算结果，受控标记只解释已知代理为何缺席。

1. 等待实体区块加载，核对场地版本和阶段。暂不允许订阅、接管或推进战局。
2. 对照实际区块票据、地形、容器、哨兵、同伴、身体数量和控制标记。仅允许被标记的存活角色没有代理。若还有在线控制者、已存在冲突身体、同伴异常、额外实体或标记与当前战局不符，维持拒绝。
3. 仅补回能证明归属的存活角色，按已提交的原参局编号、坐标与生命生成。重新验证整个场地，通过后清除标记。已死亡或已撤离者都不再生成。
4. 登录首包指定主世界。场内接管仍走原有认证。旧场地序号不能再次推进，已结算的玩家不能订阅该场。保留返回后的两颗苹果，重登不回滚。

## 试验结果

Windows、JDK 21、MC 1.21.1、NeoForge 21.1.265。每条路线单独创建一个世界。两条内存连接，一人进局，一人在主世界，另两份合成账号作为他们的队友。无游戏客户端。场内坐标 (13.5, 64, 7.5)，进入出口的时刻为 0，要求停留 10000 毫秒。一次 6 点伤害将战局生命从 20 降至 14。刻意将在线原版实体的临时生命改为 3，主世界应保持 13。

| 中断时点 | 第一次重启 | 清场及第二次重启 |
| --- | --- | --- |
| `active` 5000 毫秒，仍存活 | 恢复生命 14 的原身体，原读秒保留，接回后在 10000 毫秒撤离 | 一份撤离结果，原包在装备栏，72% 电池仍在包内 |
| `settled` 10000 毫秒，已撤离未交还 | 直接读出结果，无代理、无控制权限 | 同一份撤离结果和原包，无重复交还 |
| `death` 5000 毫秒，追加 14 点伤害，已死亡未交还 | 原角色留在主世界，战局身体不重生 | 一份死亡结果，只有已投保的 72% 电池进入待寄批次，未投保的背包单独归档 |
| C7 正常离场再接回 | 不需要补人，原代理继续使用 | 原有撤离、另一人死亡和备用返回点通过 |

三组中断分别试错维度、错批次、错战局、把仍在场的同伴误标为受控、同伴生命异常、场地多出方块和多出实体。仍存活组还取掉控制标记。每次均须无新身体、没有现场改写、不能提前订阅。测试只还原自己注入的变化。

[停服后只读核验](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/CampaignAudit.java)要求两个场地均回收、四份 PMC 结果、零活跃参局、无外键或完整性错误。主世界计分 100 / 100，试验余额 15 / 20，投保订单仅一笔 5。另读两份压缩玩家档，核对原版装备、物品、末影箱、效果、经验、朝向与安全位置。

验收初次误把嵌套物品与背包的根编号要求为相同。按[位置约束](../modules/src/admission/resources/mceft/admission-v1.sql)，电池只有父编号，背包才有装备根。死亡后[逐件回保](raid-insurance.md)还会拆开未投保的外包和已投保的电池。按两种结果分别检查原件，保留失败样本并用新目录复跑。

## 隔离复跑

仅用于 [开发任务](../modules/field-probe.gradle)。从仓库根目录启动。每个 `cut` 故意让本次专服子进程以 73 退出，跳过注销、正常关服及数据库关闭。[中断入口](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/BoundaryCut.java)检查目录、专服、两条试验连接与控制关系。Gradle 同时核对退出码与指定中断点。`cut.ok` 只表示中断成功，后续两个阶段也必须成功。`cut.witness` 仅供比对，恢复不从中取数。

```powershell
Set-Location modules
foreach ($point in 'active','settled','death') {
    $trial = [guid]::NewGuid().ToString('N')
    foreach ($step in 'cut','resumeCut','auditCut') {
        .\gradlew.bat --offline runFieldServer "-PfieldCase=$trial" "-PfieldStep=$step" "-PfieldCut=$point"
        if ($LASTEXITCODE -ne 0) { throw "保留现场 $trial $point $step" }
    }
    Get-Content "build/field-trials/case-$trial/*.ok"
}
```

另见 [C29 玩家档写入中断](raid-field-write.md)和 [C32 返回点受阻时中断](raid-blocked-restart.md)。

这是已完成同步存盘后的进程中断。不能推断未完成落盘、设备断电、存储损坏、跨版本迁移和第三方扩展也安全。中断前的空中动量、精细姿态及体力未跨进程保存，正常断线见 [C23](raid-field-handoff.md)。试验代码重新构建并重启专服即可，无正式部署、协议升级或数据库迁移。
