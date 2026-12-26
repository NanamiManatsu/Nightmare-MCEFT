# M3 A2 · 同图双场地验收

2026-12-26 · [开发单 #107](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/107) · [清单 #103](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/103) · [场地决策](../docs/decisions/008-raid-instances.md) · [A1 共同建局](raid-admission.md)

**开发服已通过两场同坐标、离线留场、首次入世和场地复用验证。** 一次只运行一台本机专用服务器，使用合成账号、服务端连接和受控地图。没有启动客户端，也没有修改正式包、试走存档或玩家档案。双人实际画面、听感及主服接入仍按[连续两局路线](../docs/architecture/raid-verification.md)验收。

## 复跑

使用 JDK 21，从仓库根目录执行。首次构建需联网获取依赖，缓存齐备后各条命令均可加 `--offline`。下列三个阶段使用同一目录，等待上一步停服并成功退出后才执行下一步。重新开始时生成新的 `fieldCase`。

```powershell
Set-Location modules
.\gradlew.bat admissionTest --rerun
if ($LASTEXITCODE -ne 0) { throw '存档检查未通过' }
$trial = [guid]::NewGuid().ToString('N')
foreach ($step in 'prepare','recover','audit') {
    .\gradlew.bat runFieldServer "-PfieldCase=$trial" "-PfieldStep=$step" --max-workers=4
    if ($LASTEXITCODE -ne 0) { throw "场地测试中止 $trial $step" }
}
Get-Content "build/field-trials/case-$trial/*.ok"
```

[启动任务](../modules/field-probe.gradle)限定本机回环地址、动态端口、白名单、正版验证及 `trial` 世界。独立目录保存六份合成整备档、`fields.sqlite` 和开发服日志。每阶段成功停服后写入同名 `.ok`。若缺标记，即使服务器进程退出码为 0 也会判失败。保留故障目录排查，不要把它当作常规世界或迁移目标。Gradle 的 `clean` 会清空构建目录。

## 检查结果

环境为 Windows、Java 21.0.1、Gradle 8.14、NeoForge 21.1.265、Minecraft 1.21.1、SQLite JDBC 3.55.0.0。使用 [depot 修订 1](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/FieldTemplate.java)，两个预置维度各管理区块 (0, 0) 内的一块区域。测试时长 30 秒，东出口需 10 秒，西出口需 4 秒。撤离和截止使用脚本推进的场内毫秒，空服区块是否继续更新按真实 tick 检查。这些值仅供复测。

| 阶段 | 操作与实测结果 |
| --- | --- |
| `prepare` | 两队各两人，西场和东场均为第 1 批。第三队等待。西场门开、窗破、箱空、雨、5 000 ms，东场门关、窗在、箱内一件、晴、0 ms。离线身体受到 6 点伤害，剩 14/20。所有连接断开后，两场实体越过 300 tick 仍在更新。另存一张过期票据。 |
| `recover` | 重启后保留两张有效票据，清掉一张过期票据。先核对世界和数据库，再恢复控制。西场一人在出口读到 5 秒后掉线，累计 10 秒时撤离，另一人离线死亡。仅剩模拟哨兵时保留到 29 999 ms，30 000 ms 封存。故意留下异常方块，第一次清场失败并隔离。修复、复检后第三队获得西场第 2 批，原回执被拒绝。东场仍在第 1 批。 |
| `audit` | 再次重启，复核西场第 2 批、东场第 1 批、门窗、物资和实体身份。到期后确认每名角色的终态记录，回收两场。逐格检查基线、实体、订阅与强制区块票据，均未残留。 |

- **首次入世**　[登录夹具](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/LoginCheck.java)实际调用服务器的入场、在线保存和移除流程，在网络序列化前记录发包。自动保存和掉线保存都写入主世界等候区。对仍在场的角色以及场地已复用的旧账号，分别检查首次登录和定位。旧主档、主档缺失时的 `.dat_old`、已移除的试验维度均先落在主世界 (0.5, 80, 0.5)，不会先生成到新局。
- **观察者**　初测发现原版会跨维度更新名单。试验服按接收者筛选名单和进出通知，切换维度时补齐双向变更。新局观察者未收到旧账号的入场实体、声音、名单或登录通知。东西场同坐标观察者只收到各自名单，西场的门更新没有发给东场。同场后双方可见对方名单，离开后双方都移除记录。
- **场况消息**　[消息验证](../modules/src/fieldWire/java/io/github/nanamimanatsu/mceft/FieldWire.java)使用项目现有地图、门窗、天气和脚步编解码器做内存往返，复核场次、时钟和接收者。普通地图不携带物资及 AI 标注。过期连接、被替换的订阅和旧批次无法取得新消息。未播放录音或测量客户端渲染。

## 存档与失败处理

[场地服务](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/FieldStore.java)复用 A1 的单写队列。A1 数据库版本为 1，试验服单独创建版本 2，互相拒绝打开。模板、场地批次和历次分配都在本地数据库中。等待队列按首次请求排队，由服务端重试，断线或重启需重新准备。已经分到场地的队伍若在提交前断线或停机，整备不变，该批次待清理。

确认区块、地形、出生区和出口后，场次、两份参局、携行物和初始场况在同一事务中提交。重启后须再次核对实际世界。场地批次历史缺失或模板变化会阻止打开该试验库。世界与记录不符时不恢复控制，清理失败时禁止分配。恢复前保留原目录及配套数据库文件，不要单删数据库、标记或维度目录。

本次 `test` 271 项和 `admissionTest` 46 项均通过，零跳过。后者含 A1 原有 27 项和 A2 新增 19 项。A2 的[分配与回收](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/FieldAllocationTest.java)、[角色与订阅](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/FieldBodyTest.java)覆盖重复请求、双队满场、失效回执、位移中断读秒、恰好到点撤离、确认未齐禁止回收和重启。[进程中断](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/FieldCrashTest.java)单独终止测试 JVM，验证写完第一人、写完场况但未提交、已提交未回包三个时点。前两次保留整备，最后一次保留原局与 72% 电池。

## 仍需实机验证

- 身体和哨兵使用无自主行为的持久实体，位置和伤害由脚本驱动。重连复用原参局，角色控制、真实玩家移动、完整伤势和 AI 行为仍待接入。天气与时钟使用 MCEFT 消息，测试没有更改主世界的天气。
- 清场确认的是角色终态已记录。物资箱使用带唯一标记的样品。A1 的携行物仍由原参局保管，第三队用另一对账号。个人结算、尸体搜取、跨局携行、SCAV、回保和维护收局留在合流验收。
- 未验证真实网络、全服聊天与其他模组消息、任意地形破坏、多区块地图、主项目返回和服务器容量。试验服同步等待少量检查，不作为生产 tick 性能数据。
- `check` 编译试验代码并运行自动化测试，启动开发服需单独执行上面的命令。常规包与仓库内含录音包均无试验维度、登录和名单钩子、A1/A2 存储或 JDBC 驱动。无需替换客户端、测试服或正式服文件。
