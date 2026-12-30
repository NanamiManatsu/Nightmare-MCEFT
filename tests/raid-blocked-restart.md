# M3 C32 · 主世界落点受阻与战局中断

2026-12-29 · [缺陷 #221](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/221) · [主项目边界 #134](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/134)

## 现象与处理

[C30](raid-player-boundary.md) 已经逐个检查待归还角色。把双点受阻与 [C26 专服中断](raid-field-restart.md) 组合时，旧的场地启动代码每次都会铺设等待台，并要求其上方为空。专服在登录检查前就会补回缺失地面，再因头部位置有石块而退出。复现组 `b221a` 在 `WaitingArea.build` 报 `Trial waiting point is obstructed`，第二次启动失败。

[试验服入口](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/FieldProbe.java)仅在首次创建试验库的独立世界搭建等待台。续跑不会改写已保存的地形。保留 [HostState](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostState.java) 在首个位置包之前按玩家核对站立净空、地面和原点的规则。没有合法落点就拒绝本次登录，其他账号继续游戏。

## 复跑

准备 [C28 整合包服务端](pack-field-host.md) 的本机条件。从仓库根目录执行，每次更换试验代号。

```powershell
foreach ($point in 'active','settled','death') {
    py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE "block32$point" --cut $point --blocked
    if ($LASTEXITCODE -ne 0) { throw "保留现场 $point" }
}
```

同一阶段不要同时选择 `--blocked` 和 [C29 的 `--writing`](raid-field-write.md)。精简开发服可以在 `modules` 运行下列命令。

```powershell
.\gradlew.bat --offline runFieldServer -PfieldCase=blocked32 -PfieldStep=cut -PfieldCut=active -PfieldBlocked=true
.\gradlew.bat --offline runFieldServer -PfieldCase=blocked32 -PfieldStep=resumeCut
.\gradlew.bat --offline runFieldServer -PfieldCase=blocked32 -PfieldStep=auditCut
```

[复现夹具](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/BlockedRestart.java)只在专用子进程内修改试验地形。已接管甲，乙仍在主世界。堵住甲原点和备用点上方，去掉备用点地面，同步保存世界。只有甲的玩家档写入被暂缓，仍以接管前核验过的主世界档为准。独立 JVM 在原有 C26 保护条件下以 73 中断。空标记 `cut.blocked` 只选择复核断言，不存储任何恢复数据。

## 检查项与结果

- Windows、JDK 21.0.1、Gradle 8.14、MC 1.21.1、NeoForge 21.1.265。精简组 `b221b` 和 12 模组副本组均只用专服合成连接，不启动图形客户端。
- 重启后两处头顶障碍和缺失地面保持原样。乙成功登录。甲第一次被拒，清除备用点头顶障碍后该点仍缺地面，第二次继续拒绝。均无入世包、位置包、主世界实体和乙可见的新成员。乙可使用正常物品接口。再存盘后，甲主档和备份的字节均未变，战局状态和场内实体一致。
- 每次只先修一个位置。核对首次坐标、甲副手书名 `BeforeCut` 和物品后再补好另一处，显式回到夹具原点。将书名改为 `AfterCut`，确认普通存盘清掉待交还标记，重新登录及第三次启动仍保留改名和主世界进度。

| 副本 | 中断时 | 首个安全坐标 | 场内结果 |
| --- | --- | --- | --- |
| `h221a` | 存活，撤离已过 5 秒 | (0.5, 80, 0.5) | 恢复一个 14 生命代理，重新接管，10 秒结算 |
| `h221b` | 已在 10 秒撤离 | (−0.5, 80, 0.5) | 没有复活代理，原包装着电池 |
| `h221c` | 第 5 秒死亡 | (−0.5, 80, 0.5) | 没有复活代理，仅投保电池进入一批回保 |

关服后另读三库和两人的主档、备份共 12 份。每库四个结果、两场回收，活跃参局清零。仅一笔 5 币保费，模式余额 15 和 20，主项目计分均为 100。原包和电量 72% 的电池各一件。模组刀具、潜影盒内容与末影箱食品正确。数据库完整性和外键检查通过。

仅验证世界已成功落盘的中断。物理断电、原始磁盘损坏、持续性外部插件、第三方私有能力、跨网客户端仍需独立验证。测试代码变动后重建、重启试验专服，不需要修改发行包或迁移正式数据。
