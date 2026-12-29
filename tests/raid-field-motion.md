# M3 C8 · 同场移动、交接和落脚

2026-12-27 · [#136](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/136) · [验收路线](../docs/architecture/raid-verification.md) · [单人动作](solo-movement.md) · [主项目隔离](raid-player-boundary.md)

## 复跑

使用 Java 21 和 NeoForge 21.1.265，在仓库根目录执行。每次用新的空白目录，停止后保留 `build/field-trials/case-<编号>/` 下的状态和证据。只有正常停服、关闭试验库、出现 `motion.ok` 且任务成功才算通过。

```powershell
Set-Location modules
$trial = [guid]::NewGuid().ToString('N')
.\gradlew.bat --offline check jar
.\gradlew.bat --offline runFieldServer "-PfieldCase=$trial" -PfieldStep=motion
```

这里的一台隔离专用服使用三名原版 `ServerPlayer`、内存连接和一个无主控的对照角色。各自的主项目物品、装备、余额、出生点与整备档都是测试数据。局内不读写实际玩家文件。

## 角色和时钟

- [共用驱动](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/MotionDriver.java)处理姿态、惯性、侧倾、移动、体力和碰撞。原有单人路线和场内主控共用这份计算。每个角色独立保留按键、位置、体力及动作阶段。只有有效主控接管原版位移，退局和断线解除接管。
- [人物绑定](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/FieldPilot.java)校验实际玩家对象、控制权、入场记录和监听订阅。动作只接收按键与朝向。负重按当局携行根内的实例逐件计数量，包内子件算一次，仓库不参与。本路线设力量 0、耐力等级 10、初始体力 60，沿用单人路线的计算与待校准项。
- [场地写入](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/FieldStore.java)按同一场的当前版本一次提交全部实测位置。服务器每步推进 50 毫秒，人数不影响速度。没有新采样的角色留在原位，仍计撤离和时限。临近截止时截断到截止时刻。
- [自动测试](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/FieldMotionTest.java)覆盖同帧移动、错误身份整批拒绝、并发写入同一版本、离线留场与在线出圈、截止时刻及恢复。试验服每步同步等候数据库，生产调度和大规模并发另测。

## 路线与实测

[动作场景](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/MotionScenario.java)只布置初始站位。进入路线后由服务器在实际方块上移动，逐步检查实体未穿墙。一次完整复跑共 463 个服务器刻，其中两人在场的路线从开局至最后一人离开为 22.85 秒。实测值用于回归，地形、起点、角色属性、脚步间距与场次时长均不能推作原作常量。

| 场景 | 判定与记录 |
| --- | --- |
| 同址关门 | 两场领队起点均为 x=1.12，z=7.5。西场甲撞停于 x≈2.70，乙未动。仅西场开门下雨，东场门保持关闭，丙仍被挡住 |
| 开包和搜索 | 甲在 x≈5.70 放包，乙在 x≈4.585 搜索。休止 90 刻后取包。甲侧倾不带动乙，乙切换监听后旧输入无效。搜索期间位置不变 |
| 交接 | 甲乙负重依次为 930/0、0/0、0/930 克。乙仓库 6 格已满，撤离后包仍在装备根，72% 的电池仍在原包内。甲装备根为空 |
| 低顶与台阶 | 两人各自在 1.5 格净高处尝试起身受阻，离开后再次起身成功，均通过半格台阶。甲先到出口，乙跟随 |
| 撤离与回收 | 甲在 10.10–20.10 秒、乙在 12.85–22.85 秒各连续停留 10 秒，短局均记为快速撤离。东场两人到时迷失。两场均回收，停服后查库只有一组放下和取走记录，一个包和一枚原电池，外键和完整性检查通过 |

初次布点时，起点到门的有效行程不足一次行走落脚。另一次甲乙相距 1.315 格，超过搜索半径 1.30 格，乙看不到包。只调整起点和停步点，保留距离规则。搜索与丢包的其他边界见[原件争用](raid-loot.md)。

## 声音和验证范围

[落脚转发](../modules/src/fieldWire/java/io/github/nanamimanatsu/mceft/FieldFootsteps.java)使用提交后的位置、真实支撑面、当前门窗和该场听者。西场各自产生 9 次落脚，对方各收到 9 次。东场丙收到自身 1 次和他人 0 次。覆盖石面、木面、不同听者的增益、重复发送、同刻重复路由、旧订阅和换订后的首包。重放旧包时使用原时间，防止 350 毫秒时效掩盖订阅错误。

报文经过当前编解码器和客户端收件逻辑。内存连接没有经过实际网络与音频设备，联机视角、网络延时、声音播放及[听感反馈](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/81)仍需单列验证。单人原路线另以一个开发客户端复跑，中断一次后完整跑完 12 条。常规使用个人方案，默认配置单独核对，结束时恢复个人方案。没有更新正式包、部署或修改日常实例。

### 联机试验的脚步播放

[场地播放器](../modules/src/fieldWire/java/io/github/nanamimanatsu/mceft/FieldPlayback.java)只消费当前角色在当前维度订阅的有效接触。混音按本人和同伴分别排队，沿用服务器确认的材质、步态、顺序和传播增益。每块为 48 kHz 单声道 960 个采样，时长 20 毫秒。独立输出使用游戏选择的设备，增益为主音量乘玩家音量。普通角色的脚步、场地外和其他声音仍走原有路径。

没有相应录音就静音。暂停、静音、切换设备、换库、退出或断开会停止旧流，恢复后只播放新接触。设备失败时只记一次，重选设备、重载录音或静音再恢复后重试。

1. 在 `modules` 执行 `./gradlew peerTest --rerun`。默认检查空库、350 毫秒过期边界外、错误连接、订阅、场次、重包和关闭。设置 `MCEFT_TEST_FIELD_AUDIO` 指向含 `sounds.tsv` 的 [active 目录](../modules/README.md#本地音效和私用构建)后，[输出测试](../modules/src/peerTest/java/io/github/nanamimanatsu/mceft/FieldPlaybackTest.java)还逐样本比对实际的石地步行和木地跑步录音，验证音量、切换、设备失败及静音清理。该测试用内存接收独立输出，不修改系统音量。
2. 按[整合包检查脚本](../tools/check_field_pack.py)在独立副本分别运行 `--navigation depot --editors` 和追加 `--recordings` 的版本。每次仅一个客户端，使用个人键位并保持副本主音量为零。核对 `client/contacts.tsv` 六列，依次为录音库加载代数、已接收、缺录音、静音、送交混音、请求启动输出。缺录音、静音与送交混音三者之和应等于已接收。静音副本的后两列都应为零。每轮的重复包都不得多计，离场后核对宿主脚步回调恢复。
3. 实际耳机响度、方向感、真实设备拔插和公网延时需人工验收。正式客户端和服务端均未启用这套试验入口。
