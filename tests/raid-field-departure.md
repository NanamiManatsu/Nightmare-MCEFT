# M3 C27 · 双人同刻撤离与原版角色交还

2026-12-27 · [缺陷 #180](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/180) · [人物隔离](raid-player-boundary.md) · [已存盘的进程中断](raid-field-restart.md)

## 复现

两人同场进入转运仓出口。到 9950 毫秒时，两人仍有控制权，原版玩家档已按主世界状态保存。最后 50 毫秒由人物驱动与场地存储一起推进。模拟时钟加速至 9950 毫秒，末步使用真实玩家实体和内存连接。每次试验都用一套新的测试档。

修复前，先交还甲或先交还乙都会在第一次返回时触发 `overlapping field bodies`。乙在最后一刻之前掉线时，更新留场代理也会触发同一错误。分别读取三套失败现场，均已有两份 10000 毫秒的撤离结果，投保只扣一次，主世界两份玩家档仍在，但场地均未回收。单看余额或结果表会漏报。

## 修复

[人物交接](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PlayerBoundary.java)在服务端线程上逐人交还。[场地](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TrialGround.java)区分同一批次已结算、仍由原连接控制的角色。要求有结果记录，原角色实体仍在本场，且没有另一具代理。在最后一人交还前暂停整场实体更新，禁止再走一步。最后一个结束控制的角色离开后再统一更新并核验当前场地。其他仍在局内的活人继续使用各自的连接和订阅。

未改变出口读秒、撤离判定、物品归属、协议和数据库结构。改动只随专用试验服重新构建和重启生效，普通模组不含该入口。

## 复跑

Windows、Java 21、Gradle 8.14、MC 1.21.1、NeoForge 21.1.265。依赖已缓存时，在仓库根目录用 PowerShell 依次运行[专服任务](../modules/field-probe.gradle)。每组第二次启动重新读同一世界和试验库。

```powershell
Push-Location modules
try {
    foreach ($order in 'first','second','offline','late_logout','separate') {
        $case = 'exit-' + [guid]::NewGuid().ToString('N')
        .\gradlew.bat --offline runFieldServer "-PfieldCase=$case" -PfieldStep=depart "-PfieldOrder=$order"
        if ($LASTEXITCODE) { throw "撤离失败 $order $case" }
        .\gradlew.bat --offline runFieldServer "-PfieldCase=$case" -PfieldStep=auditDeparture
        if ($LASTEXITCODE) { throw "重启复核失败 $order $case" }
    }
} finally {
    Pop-Location
}
```

## 实测

[双人试验](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/DepartureScenario.java)的五组都通过首次交还、场地回收、重启及重登。

| 顺序 | 发生时机 | 甲 / 乙结算时刻，毫秒 |
| --- | --- | --- |
| first | 甲先恢复主世界状态 | 10000 / 10000 |
| second | 乙先恢复主世界状态 | 10000 / 10000 |
| offline | 乙在 9950 毫秒断线，代理完成撤离 | 10000 / 10000 |
| late_logout | 两份结果写入后，乙在甲返回前断线 | 10000 / 10000 |
| separate | 乙晚进出口 50 毫秒，甲交还后乙仍能移动 | 10000 / 10050 |

- 重发上一刻请求得到过期场地拒绝。交还期间强行推进被拒，时钟保持原值。重复交还无效。结束后没有遗留控制、代理、监听或控制标记，场地已回收。
- 停服后独立读取五个数据库和十份压缩玩家档。每库两份快速撤离结果、零活跃参局、一单 5 币保费、无回保批次。9 个物品实例中，甲仍携带原包与包内 72% 电池，乙的六堆物资仍在仓库，未参与者保留胸挂。完整性与外键均通过。模式余额甲 15、乙 20，主世界计分均为 100。
- 两人的主世界坐标、生命、经验、饥饿、装备、末影箱和夜视状态均按本人恢复。以上精确时序只用专服内存连接，不覆盖公网登录、物理按键、多机延迟或写盘途中断电。

## 交叉回归

- 同一版代码另跑[两局双端观察](pack-observers.md)和旧图复访。使用正式包 1.0.0 的两个本地副本，1280×720，P 方案。首局在 25250 / 28000 毫秒离场，重启交换角色后为 24250 / 27000 毫秒。四次均正常撤离。胜方按局交换，败方收到版本变化拒绝。两端共 409 条旁观记录通过。这两局有时间差，同刻撤离的证据见上表。
- [掉线接管](raid-field-handoff.md)与[双人落点](raid-field-landings.md)回归通过。普通助跑跳相遇仍按原样记录重叠，裁决待定。无效交还顺序和跳过第一阶段都在启动试验服之前被拒。
