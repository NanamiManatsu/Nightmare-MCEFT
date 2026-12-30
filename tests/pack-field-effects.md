# M3 C33 · 魔法状态和过去维度回程点

2026-12-29 · [验证 #223](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/223) · [缺陷 #225](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/225) · [物品与传送 C28](pack-field-host.md) · [客户端显示](pack-host-ui.md)

## 从哪里发现问题

[C28](pack-field-host.md) 能拒绝战局角色跨维度，却挡不住传送前就已经发生的写入。此次使用 12 个服务端模组的副本，调用已安装模组的公开接口。两条内存连接分别使用合成身份。甲带有 Hanna 身份，乙带有 Emma 身份，两人均处于变身状态。甲在西场，乙留在主世界。

[夹具](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostEffects.java)为两人设置 40 刻的强制下蹲状态。内存连接不会由专服网络循环驱动，初次空等 20 刻时，乙也未获得任何效果，不能据此证明隔离。[场景](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/BoundaryScenario.java)现在连续 20 个服务器刻逐个调用真实玩家更新，然后读取下蹲、可飞行、过去 40 刻内水平和垂直各 1 格范围的访问记录。回程点检查另行直接调用清空与记录接口。

| 观察项 | 修复前甲 | 修复后甲 | 同时留守的乙 |
| --- | --- | --- | --- |
| 被强制下蹲、获得飞行许可 | 均是 | 均否 | 均是 |
| 当前位置附近的访问记录 | 1 | 0 | 1 |
| 夜视剩余时长，刻 | 6001 | 6001 | 5983，入场前 6003 |
| 主世界饱和度 | 2.50 | 2.50 | 光环生效，2.50 升至 2.52 |

修复前甲的玩家档中，人物维度仍是主世界，但 `PastReturnDimension` 变成了 `mceft_fields:west`，回程点变成 (13.5, 64, 7.5)。这是直接调用接口后落盘的结果，不能推断成战局中自动生成了传送门。修复后甲的回程点始终是主世界 (-0.5, 80, 0.5)，偏航 30°。乙的独立记录是主世界 (1.5, 80, 0.5)，偏航 90°。乙后来从备用点回到主世界，原有门的记录仍然不变。

## 接管范围

- [玩家更新](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldMagicEventsMixin.java)仅跳过受控角色的魔法更新回调。其他玩家、原生玩家更新、断线清理照常运行。没有移除身份标签，也没有全局停用模组。
- [能力入口](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldMagicAbilityMixin.java)限制魔法键、接受、选名、法术和飞行刷新。交换双方只要有一人受控，整次交换跳过。实测涵盖交换双方顺序和飞行刷新，未逐项施放每种魔法。
- [返回接口](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldPastPortalMixin.java)在返回点读写和传送副作用之前按角色判断。主世界仍能清空和重设记录。战局中的返回和命令尝试不改变冷却、维度或坐标。
- [主世界状态](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostState.java)只暂停并交还当前模组使用的原版飞行许可和正在飞行两个标志。乙换入东场之前已获许可并开启飞行。检查发送前最后一份能力包和服务端状态，入场前两项都开启，场内都关闭，交还时都恢复。没有用旧存档整份覆盖当前角色。

## 复跑

沿用 [C28 的环境](pack-field-host.md#如何复跑)，保留原始实例。Windows、JDK 21、Minecraft 1.21.1、NeoForge 21.1.265。按用例换新的代号。魔法、审判及过去维度分别为 2.0.0、1.0.0、1.0.2。

```powershell
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE normal33 --effects
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE blocked33 --effects --cut active --blocked
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE death33 --effects --cut death --writing partial
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE settled33 --effects --cut settled
```

[运行器](../tools/check_field_host.py)每组执行三次启动，串联 [C30 正常注销](raid-player-boundary.md)、[C32 两点受阻](raid-blocked-restart.md)、[C29 单份存档写入中断](raid-field-write.md)或 [C26 撤离后停服](raid-field-restart.md)。在 `modules/build/field-trials/case-<代号>/` 的阶段日志核对 `C33 actor`、`C33 restart`、三条 `C33 flight packet`、`C33 handoff` 和 `C33 audit`。正常组和中断组分别用 `home.ok` 与 `auditCut.ok` 作为末次启动标记。模组、玩家档和日志只留在本机。

## 验证边界

C33 内存连接对能力包取证止于序列化前。[C34 联机复核](pack-linked-effects.md)另测已变身角色的客户端身份与许可。完整审判场景、其他模组授予的飞行属性、直接改写私有数据、真实传送门和线上接入需另验。YSM 原生库错误 54 仍在，版本检查偶有连接失败。普通包不含本试验。仅重建并重启隔离试验服，无存档迁移和线上部署。
