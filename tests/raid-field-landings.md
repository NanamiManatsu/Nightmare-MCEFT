# M3 C25 · 同一落点的占用检查

2026-12-27 · [专服对照 #173](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/173) · [攀爬修复 #174](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/174) · [普通跳跃待定 #175](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/175) · [动作验收表](action-interactions.md)

## 结论

[跨越受阻时的处理](../docs/design/action-interactions.md)已要求复查路径和落点。原检查能识别方块，却漏掉了在目标上站稳的角色。原版 1.21.1 的 `EntityGetter.getEntityCollisions` 会先筛选能作为硬碰撞体的实体，`noCollision` 不能单独证明落脚处没有人。

[场地](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TrialGround.java)按场地批次、战局和状态序号保留一份同刻的存活参局角色范围。位置取已提交记录，尺寸取第一次移动前的在线实体或代理。每人忽略自己。同一刻内按任一顺序处理角色，都能读到相同的位置。下一刻重新取样，角色死亡或离场即不再占位。清场后释放快照。

[障碍检查](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/DepotObstacle.java)在选路、沿途每段和终点的原版检测之外复查这些范围。[在线和留场运动](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/MotionDriver.java)用同一规则。不新增落点预约、抢先顺序或推挤系数。提交前未通过时仍依原松键条件判断普通跳跃。已经提交的跨越受阻后停止，无支撑时下落。保持已有消耗，不补发跳跃。

## 试验与结果

Windows、JDK 21、Minecraft 1.21.1、NeoForge 21.1.265。隔离专服使用三条内存连接。甲乙同场，丙在另一场从甲的同坐标出发作为对照。四份合成档案，另一场的第四名角色没有控制输入。甲携带 930 克，乙空载，丙携带 850 克，均使用这条路线的力量 0、耐力 10。每组 30 刻，每刻 50 毫秒。仅在各组之间重置起点、控制器和朝向。重连继续用原身体。无游戏客户端和实体按键。

[十一组对照](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/LandingScenario.java)在第 7 刻开始动作。攀爬时按空格并前进，第 8 刻取消未决按压，避免松键回退为普通跳跃掩盖净空结果。半砖高 0.5 格，人物宽约 0.60 格。重叠按实际碰撞体相交的采样刻数计算，仅统计这 30 刻，未推断持续时间上限。

| 组别 | 修复前 | 修复后 |
| --- | --- | --- |
| 相向攀爬，正反序 | 各有 17 刻重叠 | 两人各中断一次，站在台阶两侧，中心间距约 0.664 格。零重叠 |
| 侧向错开 0.68 格 | 无重叠 | 两人均能完整攀上 |
| 已起步后有人侧移进入落点，正反序 | 各有 20 刻重叠 | 在第 9 刻有人进入，下一刻中断，甲落回地面。零重叠 |
| 甲在第 8 刻断线，位置随后被占 | 补测 | 替身中断一次、落回地面，第 18 刻重接，无重复身体或跳跃 |
| 乙已站稳，在线或第 5 刻断线 | 在线重叠 20 刻，离线也发生挤推 | 两组均未开始攀爬，甲只走了一小步。没有攀爬扣费或身体重叠 |
| 乙的留场角色死亡后再试 | 已能通过 | 原位置释放，甲与另一场对照均通过 |
| 相向助跑跳，正反序 | 两组各有 9 刻重叠 | **尚未解决。** 只核对起跳、资源和落地，不把重叠写成必须通过的条件 |

三对正反序各逐刻核对两人位置，旧订阅、跨场输入与重复序号均被拒绝。死亡后检查结算标记和代理清除。清场后两组区块正常卸载。另复跑 [C8 双场换包](raid-field-motion.md) 和 [C23 断线留场](raid-field-handoff.md)。本组轻装低台阶的攀爬腿部消耗为零，非零消耗受阻的情况由[动作规则测试](../modules/src/motionTest/java/io/github/nanamimanatsu/mceft/motion/TraversalTest.java)单独覆盖。

最终专服两次重跑各用 375、374 刻。另以魔暗正式包 1.0.0 副本和个人按键方案进行[两客户端交替重连](pack-rejoin.md)。甲入区 2400 毫秒时断线，接回后在 12400 毫秒撤离。乙入区 2200 毫秒时断线，留场至 12200 毫秒撤离。两份主世界存档均通过比对，主项目余额各 100，局内分别为 15 和 20。该轮未走落点路线，不能代替真人争位。

## 普通跳跃仍待裁决

两人在第 7 刻起跳、第 23 刻第一次落地，各耗 13.16 体力。第 22 至 30 刻碰撞体相交，落稳后两人中心仅相距约 0.014 格。普通跳跃没有攀爬的目标点，不能直接套用终点检查。[本地参考与动作顺序](../docs/research/39-action-order.md)未证明官方同刻相遇的裁决规则。

建议在同高相向接触处限制双方继续靠近的水平位移，保留竖直运动和已有费用。垂直压顶、沿墙侧让、狭道和站稳者优先仍需维护者确认。暂不改变普通跳跃。没有验证真实玩家延迟、动画、任意地形和多人同刻占用狭窄通道。

## 复跑

在 `modules` 下用新的试验代号执行。观察日志中每组的 `overlap`、`first`、`last`、起跳、落地与中断计数。体力列为动作开始前后单刻的净差，负值表示恢复。只有正常保存、试验标记和构建都完成才算运行结束。

```powershell
.\gradlew.bat --offline runFieldServer -PfieldCase=landing25 -PfieldStep=landing
```

重建并重启试验端。无新增协议字段、数据库迁移和正式服部署。
