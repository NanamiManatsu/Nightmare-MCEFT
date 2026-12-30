# M3 C22 · 联机起跳与开包

2026-12-27 · [#166](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/166) · [动作验收表](action-interactions.md) · [跳跃参数依据](../docs/research/38-traversal.md)

## 2026-12-30 整格跳高复测

个人 P，魔暗正式包 1.0.0 副本，单客户端 1280×720。按下方第一条命令更换新代号，保留 `--navigation depot --jump --editors --recordings`，将 `--revisit fresh16` 换为 `--frames mix`。两次原地起跳各用 10 刻，脚底最高 Y=65.09109。逐刻核对高度与接地，蹬地取消、空中开包、落地开包、重载、撤离均通过。离线重放能拒绝八项损坏记录。实际跨整格另见[单客户端木桶试走](manual-field.md)。

第一代输出还没有动作接触，在重载前有两次停止记录，最大轮询间隔 75.5 毫秒。第二代收到 13 次接触，全部开始混音，有非零数据，无缺录、替换或停止记录。设备增益为零，本次没有验收耳机听感。

## 2026-12-29 复测

12 月 29 日版从最后一个地面样本到静止起跳后接地共 10 刻，离地最高 0.369 格。沿原路线重跑资源重载、准备取消、空中开包、落地开包和撤离。检查会区分起跳、落地和半格台阶下落。见[当前试验](manual-field.md)。以下保留原版本的输入与测量记录。

## 输入与判定

个人方案的空格经游戏键盘入口进入 [Intent](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PeerProtocol.java)。隔离场地试验协议升至 4，需同时重建并重启回环两端。每包普通边沿和空格合计最多 8 条。空格只传正整数按次编号、按下 / 松开 / 取消，松开附毫秒数。大于 600 毫秒统一传 601。拒收内部动作 JUMP、负时长、越界编码或把屏幕阻断与动作混在一起的包。

[服务端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PeerPresses.java)先核对角色、场次、连接与包序，再以每刻一份输入推进。松开必须匹配尚未结束的按次，采用客户端记录和场地实际持有时间的较大者。两者任一超过 600 毫秒都不能短按起跳。客户端同刻发来的按下与松开可以成对，但不能指定落点、消耗或结果。只知道服务器观察到的按键时间，不能证明玩家物理按住了多久。

按键失联、开包和失焦沿用停步规则。订阅更换后旧按次失效，新连接可从 1 重新编号。已离地的动作继续，未离地的准备取消。这里的更换订阅与离线留场单独测试。

## 复跑

Windows、JDK 21、Minecraft 1.21.1、NeoForge 21.1.265。用[既有整合包对照](pack-paper.md)中相同尺寸的基线和一份旧地图样本，替换下列本地案例名。脚本只读原实例。每次使用单个发行客户端、本机独立试验服和个人方案。首尾核对主项目物品、绑定和地图记录。录音库按 [C21](pack-editors.md) 准备，副本静音。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE jump22a --baseline small16 --navigation depot --jump --editors --recordings --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE jump22b --size 1920x1080 --baseline large16 --navigation bare --jump
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE jump22c --baseline small16 --navigation wrong --jump --editors --recordings --revisit fresh16
```

[逐刻核对](../tools/verify_field_jump.py)使用副本的 `client/jump.tsv` 和 `server/jump.tsv`。客户端按收到的位置与体力记账。服务端每 50 毫秒记录一次实际移动、输入、碰撞、阶段、体力及接触次数。输入到达前默认停步，开包次数从收到首个按下算起。先跑起跳，再恢复走路、开门、失焦重按、开包读图、穿过矮顶、撤离和返回。

## 本次结果

| 场景 | 实际结果 |
| --- | --- |
| 按住 800 毫秒后松开 | 服务端判为长按，无起跳准备，无扣费 |
| 短按后约 100 毫秒开包 | 准备中断一次，未离地，无扣费，关包不重放 |
| 短按后首个离地回包开包 | 包内继续上升和下降，回到原位置，关包后继续下一次操作 |
| 短按后首次观察到着地就开包 | 服务端自落地刻起将 8 刻限制递减至 0。客户端可跳过中间回包，但不能错过已经采到的首次落地，也不能晚到限制结束 |

力量 0、耐力 10，负重低于首档门槛。两次有效短按分别准备 300 毫秒、扣 13.16 点身体体力。水平位置保持不变，脚底从 64 升至 64.3684375 再回到 64。原地竖直初速度 2.7 格/秒，重力 9.81 格/秒²。Minecraft 1.21.1 的 Entity.move 忽略长度平方不超过 10⁻⁷ 的位移，顶点一刻的 0.0001125 格落在该范围。两次落地都小于[当前 0.65 格接触门槛](../modules/src/main/java/io/github/nanamimanatsu/mceft/audio/step/StepCadence.java)，该段没有脚步或落地事件。听感和这条门槛的取舍留给声音复核。

携带正确图、未带导航物品、带错图三轮的入场质量依次为 1081、930、1081 克，分别在 22.75、22.75、22.90 秒撤离。每轮收到本人接触 9 次，其他玩家 0 次，重复包拒绝 1 次。各轮另在临时副本构造 20 种错误记录，包含缺刻、错误按次、落点、资源、开包、重复接触和未恢复，均被检出。

[输入边界用例](../modules/src/peerTest/java/io/github/nanamimanatsu/fieldprobe/PeerPressesTest.java)分别用两端时长验证 590、600、610 毫秒。前两组通过准备门槛，后一组拒绝。另测同刻按放、重复、乱序、取消、同刻开关包、输入断档、替换订阅、队列溢出和非法编码。

仅覆盖回环和程序输入。真实丢包、手动按键、助跑与障碍、两人争落点、断线期间的物理状态、远端旁观和听感仍按 J1、J3、I1、N1 分项验收。未修改正式玩法、角色数值、声音库或整合包配置。

## 客户端跳过首刻的对照

2026-12-29 · [#198](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/198)

一次回放在 5800 毫秒看见脚底高度 64.001125，下一次采样为 5900 毫秒的 64 格，当即开包。服务端 5850 毫秒着地，限制从 8 刻降到 7 刻，5950 毫秒收到请求时还剩 6 刻。旧检查要求开包画面恰好显示 8 刻，导致本次误报。

[核对脚本](../tools/verify_field_jump.py)分别检查两条时间线。客户端必须在第一次看见离地和着地时分别开包，服务端必须逐刻保留完整轨迹和 8 至 0 的限制。开包到达时限制已经结束仍会报错。

在仓库根目录执行 `py -B -X utf8 tools/check_jump_evidence.py 代号`，代号取上述带跳跃的完整副本，可一次传入多组。[回归工具](../tools/check_jump_evidence.py)在内存中对照原记录和恰好采到首刻的情况，另改动首次着地、首次腾空、提前开包、非法时间、服务端缺刻、多余接触、减速未结束和双方一致但偏离重力的轨迹，各自应被拒绝。不会改写原记录。
