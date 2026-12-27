# M3 C23 · 断线后继续落地

2026-12-27 · [#168](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/168) · [动作顺序](../docs/design/action-interactions.md) · [N1 复测清单](action-interactions.md)

## 重现

在[隔离专用服](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HandoffScenario.java)上，两个角色处于两个不同场次的同构转运仓。服务器每刻记录脚底位置。第 2 刻轻按空格，第 10 刻断开西侧的连接。此时两边的高度均为 64.2946375 格。修复前第 11 刻西侧仍为 64.2946375，东侧升至 64.3438，比较失败。原先离线代理没有重力，只走战局计时，重登时才按经过时间补算静止恢复，跳跃动量与落地限制丢失。

## 处理

- [动作驱动](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/MotionDriver.java)移交身体、体力、方向、负重、动作阶段、速度与剩余限制，清掉持续输入和未提交准备。旧的玩家、连接和按键队列不进留场数据。重接前先核对批次和最后推进时刻，换订阅、恢复碰撞高度，首次采样保持停步。
- [在线与离线共用的运动计算](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/MotionPhysics.java)在场内实体上做实地碰撞。移动前后保持角色自身的碰撞箱，检查天花板、墙和脚下实际支撑。原生代理不另走重力。跨越检查只保留确认时的几何信息，每次查询绑定当前实体并在返回前解除。
- [场地](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TrialGround.java)和[战局存储](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/FieldStore.java)每 50 毫秒将在线与离线的落点同批提交。服务器按活动连接、参局号、战局和版本复核，不允许替在线玩家写入离线位置。死亡和已结算角色不再运动，场地退役时清空临时状态。

## 对照与结果

Windows、Java 21、MC 1.21.1、NeoForge 21.1.265。独立服使用两条内存连接和两个等负重角色，不开游戏客户端。对照角色始终连接，在另一角色断线期间同样没有主动输入。每刻对照位置，重接后对照身体、体力、动作计数、限速和接地。旧订阅和旧玩家对象的重放一律拒绝。

| 断开时机 | 重新接管结果 |
| --- | --- |
| 第 10 刻，已离地 | 第 15 刻仍在空中，脚底 64.2950875 格，体力 48.5725，累计起跳 1 次 |
| 第 34 刻，起跳准备中 | 第 40 刻站在 64 格，体力 53.5225，累计仍只起跳 1 次。准备取消 1 次 |
| 第 61 刻，着地刚进入 8 刻限制 | 第 65 刻剩 4 刻，体力 43.085，累计着地 2 次 |
| 第 81 刻，助跑后腾空 | 断线后仍向前，关闭的门阻挡角色。第 107 刻停在横坐标约 2.70，脚底 64 格，体力 36.1125，累计着地 3 次 |
| 第 121 刻，空中断开后遭到致命伤 | 第 123 刻结束比较。死亡清掉代理与留场数据，接回时没有控制权。重复读取为同一份结算回执，下一刻不再移动 |

曾在刚清场时立即停服，试验进程在区块卸载阶段未退出，该轮不计通过。现在先核对场地完整清空和退役，再等两个试验区块卸载，最后验证正常停服、保存和通过标记。[C8 移动换包](raid-field-motion.md)在 463 个服务端刻后通过，双方各收到本人和他人接触 9 次，另场收到他人接触 0 次。

另用[原有双客户端回环](pack-rejoin.md)复测真实游戏连接，1280×720，魔暗正式包 1.0.0 隔离副本，复访旧图。两名玩家轮换主世界与战局身份，均于 2350 毫秒进入撤离区。第一名于 2500 毫秒掉线，4950 毫秒接回，同步恢复 1.35 格蹲姿碰撞箱。第二名于 2550 毫秒掉线，重登前已撤离。两人均于 12350 毫秒结算，各自剩 14 生命，试验余额 15 / 20，主世界均为 100。原存档、两个批次和四份回执校验通过。此回环检验蹲姿撤离，腾空对照使用上面的独立服内存连接。

## 复跑与局限

使用新的本地编号，重建两端。手动或整合包复跑使用个人方案 P。现场脚本用服务端动作意图，无物理键盘输入。

```powershell
Set-Location modules
.\gradlew.bat --offline check jar
.\gradlew.bat --offline runFieldServer "-PfieldCase=$([guid]::NewGuid().ToString('N'))" -PfieldStep=handoff
.\gradlew.bat --offline runFieldServer "-PfieldCase=$([guid]::NewGuid().ToString('N'))" -PfieldStep=motion
```

检查各自 `build/field-trials/case-<编号>` 下的 `handoff.ok` 和 `motion.ok`。[存储用例](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/FieldMotionTest.java)另外覆盖并发写入、过期版本、跨场、重复归属、死亡、倒计时结束和重开数据库。持久化核对的是已提交位置和时钟，动作进度在运行中的战局内存中。未验证进程崩溃后逐帧续跳、跨越中断、两人争同一落点、真实网络条件、旁观与听感。
