# M3 C24 · 从另一端观察起跳与蹲高

2026-12-27 · [验证 #170](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/170) · [缺陷 #171](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/171) · [动作验收表](action-interactions.md)

## 依据与边界

本地 1.3.5.48982 样本的声明索引 D 420322、420378 分开记录旁观移动、姿态档位、接地和跳落信息，D 412439、412451 对应跳落状态。这些记录无法确认网络频率、插值、动作混合和多人争落点的裁决。参见[输入顺序](../docs/research/39-action-order.md)及[跳跃证据](../docs/research/38-traversal.md)。下述节拍与容差仅用于本项目的隔离场地。

两台客户端分别启动自己的 P 方案和输入队列。为防后台窗口抢焦点，由回放向按键路由交付按放，手动硬件输入另验。房间开门前，甲乙沿同一直线分开 1.9 格，依次在 400、3200 毫秒后轻按空格，各自再过 1050、2050 毫秒按 C，6200 毫秒后恢复[换包或分场路线](pack-peers.md)。分场时两端各自在本场相同位置行动。

- [服务端记录](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ObserverAudit.java)取实际运动结果，每 50 毫秒记录两个席位。局内序号、身高、脚底、眼高、负重、接地与接触计数留在试验目录。
- [客户端记录](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PeerObservation.java)读取本机世界里已出现的另一名玩家的实体、碰撞体与眼高，同时对准对方留图。无另一人时必须没有实体记录和专用截图。重启后按新局重新取样。
- [离线比对](../tools/verify_observer.py)在停服后按场内时间校对。要求样本单调、最大间隔 250 毫秒、匹配时刻的碰撞体和眼高误差不超过 0.00001 格。原版插值保留，脚底需在最近 300 毫秒实测轨迹外扩 0.002 格以内，只出现一次跳跃且至少达到 0.24 格。接地标志按权威时刻核对，允许视觉上的脚底稍后落下。另查离场、姓名绘制、地图、按键、背包、电池、结算及回执。

## 复现与处理

修复前，两局四次观察都将 1.35 格的最低碰撞体显示为 1.50 格，眼高从服务端的 1.17 变成 1.27 格。刚进场时，另一端还会把站在地上的人记为离地。第一局甲实际在 750 毫秒起跳、1300 毫秒接地，乙眼里的接地标志从开场一直为假，直到 1350 毫秒才第一次变真。

[回环协议](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PeerProtocol.java)从 4 升到 5，试验两端均需重建和重启。同房间内最多另一名玩家。[发送端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PeerScenario.java)先检查存活、同维度、可见性及原版跟踪关系，仅附现有实体号、归一化身高和接地位。没有目标时只写一个零字节。没有对方坐标、账号、背包、按键和属性明细。[接收端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ObservedBody.java)限当前订阅、有效时刻、绑定维度及已存在的远端玩家。复用本人的高度计算，清除时移除尺寸覆盖。原版仍负责跟踪、脚底位置插值与可见姿势。未调整移动值、负重或声音。

## 复跑

沿用 [C17](pack-peers.md) 的环境和 C16 基线。每组换新代号，串行运行。只在相互观察与分场对照时开两个隔离客户端。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE watch24 --baseline small16 --pair rounds --observe --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE apart24 --baseline small16 --pair apart --observe --revisit fresh16
```

## 实测

Windows、Java 21、Minecraft 1.21.1、NeoForge 21.1.265、魔暗正式包 1.0.0 隔离副本，1280×720。两局都先用独立服务器和两份发行客户端同局复现，再以相同流程复测。第二局沿用上一局的测试档、旧图和目录，重启服务端及两端客户端。

| 同局 | 甲 / 乙负重，克 | 两端采样数 | 甲 / 乙撤离时刻，毫秒 | 旁观最高离地，格 |
| --- | --- | --- | --- | --- |
| 首局 | 930 / 0 | 95 + 123 | 25100 / 27800 | 0.3384 |
| 重启后 | 0 / 930 | 123 + 120 | 24200 / 26800 | 0.3361 |

461 个样本中，匹配时刻的高度、眼高和接地检查通过。每人原地起跳、落地各一次，服务端最高离地 0.3684375 格。两轮都没有原地脚步或落地接触事件，开门后甲收到本人 8 次、乙 9 次，两端互听计数匹配，各拒绝重复包一次。低姿截图可见下蹲，画面截取延后到蹲姿保持 300 毫秒以避开上一帧。主世界身份、装备和按键恢复，局内姓名隐藏。

异场同坐标对照中，甲 930 克，乙 850 克。两端各采集 124 次，未看到对方姿态、实体或姓名，来自其他角色的接触均为零。两边各自按原路线结算迷失。离线另用内存变异检查同场 26 项和异场 23 项，缺刻、跳落计数、位置越界、观测串场、失效蹲高等错误都被拒绝。修复前的两份原记录同样触发错误。

这里检查的是局域回环中的实体尺寸、原版蹲姿和接地信息。未测试公网延迟、真人听感、多人同一落点的裁决、逐档骨骼动画或原整合包在线服。临时地图、日志、图片与键位留在本机。
