# M3 C6 · 单台开发服的连续两局

2026-12-27 · [#132](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/132) · [M3 清单](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/103) · [验收路线](../docs/architecture/raid-verification.md)

两条路线共用一次争用的步骤，各自在新世界从头执行。使用 [A2 双维度](raid-fields.md)、四份独立的测试整备档、服务端合成连接和实体代理。所有变动均在隔离目录内。服务器真实启停，战局时间按指定毫秒推进，邮件和冷却使用独立的测试时钟。普通客户端、专用服和发布包均不加载这些入口。

## 复跑

在仓库根目录用 JDK 21 执行。依赖已缓存时可以在每条 Gradle 命令后加 `--offline`。每步都等上一个进程成功退出，保留失败目录，新建编号从头再跑。

```powershell
Set-Location modules
.\gradlew.bat check jar --max-workers=4
if ($LASTEXITCODE -ne 0) { throw '模块检查失败' }
function Invoke-DepotTrial([string[]]$Steps) {
    $trial = [guid]::NewGuid().ToString('N')
    foreach ($step in $Steps) {
        .\gradlew.bat runFieldServer "-PfieldCase=$trial" "-PfieldStep=$step" --max-workers=4
        if ($LASTEXITCODE -ne 0) { throw "中止 $trial $step" }
    }
    Get-Content "build/field-trials/case-$trial/*.ok"
}
Invoke-DepotTrial -Steps exchange,overlap,returnTrip,finalStock
Invoke-DepotTrial -Steps exchange,reenter,rescue,reconcile
Invoke-DepotTrial -Steps prepare,recover,audit
```

[运行任务](../modules/field-probe.gradle)为每组单独创建世界和 SQLite 库。只监听本机、随机端口、白名单和在线验证。每一步有独占的 `.started`，只有检查通过才写 `.ok`。同一目录不能混用两条路线，也不能重复已执行的阶段。最后一组复跑 A2 原有入口。

## 现场核对

[场景脚本](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/CampaignScenario.java)通过服务端接口执行。甲乙在西场，丙丁在同图东场。甲携带帆布包，内装一块 72% 电池。乙的 2×3 仓库已有六组占位物。两件物品全程按实例 ID 和父子关系核对。

| 阶段 | 预期和已观察结果 |
| --- | --- |
| exchange | 甲丢包。乙开始搜索，1 秒后取消再搜。两人使用同一地面版本取包，乙先得，甲被拒。重放只产生一份回执。两人在撤离区计时 5 秒后断线并停服。 |
| overlap | 重启后撤离计满 10 秒，乙的满仓不妨碍原包装在身上。东场回收后甲乙进入东场第二批次，西场第一局仍在计时。乙丢包，甲搜索，同版本请求改为甲先到，原包回到甲。 |
| returnTrip | 重启后拒绝第一局迟到的取包，清理旧场未改变第二局的角色。第二局甲乙带着各自物品撤离。 |
| finalStock | 再次启动，甲的装备中有原包及电池，乙仓库仍占满六格。 |
| reenter | 另一条路线从新的 exchange 开始。14,999 毫秒仍在局内，15,000 毫秒完成离线撤离。乙带原包再投保进西场第二局，死亡后用同账号 SCAV 在原场重新搜索取包。东场丙死亡。两场维护剩 1 毫秒时停服。 |
| rescue | 重启后保留维护标记和剩余时间。离线生还的 SCAV 仅结算一次，PMC 死亡结果保留。乙把包转到临时仓，东场只留下丙的投保胸挂待寄。 |
| reconcile | 再次重启，重放移交未重复入库。乙腾出六格、存入原包、确认销毁六组占位物并处理 SCAV 余物。模拟邮件时钟前进 10,800 秒，丙的胸挂只领取一次，甲乙都没有该包的回保件。 |

[最终检查](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/CampaignAudit.java)关闭写连接后只读打开数据库。两份库都通过 SQLite 完整性和外键检查，分别有三场已回收、六份 PMC 结果、零活跃角色、零未完成移交。两份库各有一个原包和一块电量 72% 的原电池。第一份由甲装备，第二份在乙仓库。两条路线的 SCAV 结果数和回保领取数分别为 0、0 和 1、1。

## 验证边界

Windows 11、Java 21.0.1、Gradle 8.14、Minecraft 1.21.1、NeoForge 21.1.265、SQLite JDBC 3.55.0.0。两条路线各四次顺序启动，A2 三次。时间和位置由测试指定，同版本的两个现场请求按顺序提交。真正并发、进程强停和规则来源见[搜索](raid-loot.md)、[PMC](raid-campaign.md)、[SCAV](raid-scav.md)、[回保](raid-insurance.md)及[维护](raid-maintenance.md)。这里验证正常停服再启动。尚需双客户端传输、画面与声音、主项目资产隔离和正式包副本验收。
