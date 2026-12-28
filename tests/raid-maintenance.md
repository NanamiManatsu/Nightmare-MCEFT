# M3 C5　计划维护和意外中断

2026-12-27 · [#130](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/130) · [维护定案](../docs/design/raid-outcomes.md#计划维护收局) · [计时证据与局限](../docs/research/22-raid-weather.md#计划维护提前收局) · [关局回保](raid-insurance.md)

## 复跑和边界

在 [modules](../modules/) 内使用 Windows 11、JDK 21.0.1、Gradle 8.14、NeoForge 21.1.265 和 MC 1.21.1。试验使用隔离的 [v7 库](../modules/src/admission/resources/mceft/maintenance-v7.sql)，不升级原数据库。不向真实服务器发通知或执行停机。

```powershell
.\gradlew.bat --offline admissionTest --tests '*Maintenance*' --rerun
.\gradlew.bat --offline check jar
```

维护者实测和项目决策确定 600 秒上限与幸存自动撤离。样本支持重算截止和幸存提示。断线、短局和同刻优先级按本项目规则验收。40 分钟场景用于测试倒计时，30 秒场景沿用试验路线。主机提供有效战局毫秒，停机时长只影响收件等现实时间服务。

## 试验结果

| 操作 | 预期与核验 |
| --- | --- |
| 40 分钟局在第 18、30、34 分钟收到通知 | 分别在第 28、40、40 分钟截止。剩余 601、600、599 秒分别变为 600、600、599 秒。重复通知、重连和恢复沿用首次截止 |
| 还剩 3 分钟时中断 1 天 | 恢复后剩 3 分钟，保留维护标记。普通局已过 24 分钟后停机 20 分钟，恢复仍剩 16 分钟，普通到期仍迷失 |
| 同服两局收到通知 | 同一事务登记两个场次的各自截止。队列和已占场地但未完成的准备请求取消，装备不动。停止新 PMC、SCAV 和自动建局，已入场角色仍可重连。所有目标封场后由主机明确恢复接入，场地仍需通过清理检查 |
| 撤离、伤害和放弃 | 在更早时刻已完成的撤离不吃之后的伤害。同一采样时刻先处理致命伤，再检查已完成的正常出口，再处理明确放弃，最后处理其他幸存者。恰好完成读条可获出口，差 1 毫秒的自动撤离没有出口。警告取消、错误身份和旧连接都不能确认放弃 |
| 生还、物品与任务 | 自动生还保留原有带勾，不补经验、时长或带勾，出口为空。入场原物与战局新拾取物分开验证。低于 200 经验且早于 420 秒的实际撤离仍按匆匆逃离。未完成搜索不夺取物品。确认放弃按迷失，放弃前丢下的合格投保物仍可回保 |
| 本人 SCAV 断线 | 保留 PMC 既有死亡结果。SCAV 自动撤离后只记一次信誉、冷却与移交。重登先整理临时仓，原包电量 72%，不会再收到回保副本 |
| 七处独立 JVM 强停 | 维护事务覆盖取消后、两场之间、提交前和提交后。到期事务覆盖首位 PMC 写入后、提交前和提交后响应丢失。未提交状态从上一完整采样恢复。已提交的结果、原件和冷却均不重发 |

## 宿主约定

[维护服务](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/MaintenanceStore.java)的通知、恢复接入、批量伤害均限可信主机调用。通知作用于这份试验库的全部场次。主机先核实当前场地和玩家会话，再提交同刻有效事件。过期会话或错场请求需要剔除，不能用客户端时间推进战局。维护结束在所有目标完成后才能恢复新接入。未清空的 SCAV 整理保存在档案内，不要求玩家在停机前处理。

未覆盖正式运维、真实外网延迟、人工听感、正式部署、完整任务结算与身体状态。普通模组不包含该试验服务。

## 局内维护提示和管理员操作

2026-12-29 · [#197](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/197) · [客户端与服务端副本](pack-check.md) · [重接路线](raid-field-rejoin.md)

仅回环、白名单限制的试验专服注册下列命令。控制台或权限等级 4 的操作员可用，等级 3 及以下不可用。聊天执行时保留开头的斜杠，控制台可省略。所有操作都局限于本次试验库，命令本身不会停机。

| 操作 | 行为 |
| --- | --- |
| `/mceftmaintenance status` | 查询当前是否有公告。生效时显示维护编号和目标战局总数 |
| `/mceftmaintenance announce` | 有运行中的试验战局时创建维护编号并立即执行。已生效时拒绝另一份公告 |
| `/mceftmaintenance announce <UUID>` | 指定维护编号。用原编号重试会读回首次结果，不能延时 |
| `/mceftmaintenance reopen <UUID>` | 所有目标战局封账后才能解除。编号错误、战局未结束时保留原公告，重复解除不会重复发奖 |

同一订阅只下发一次本场的公告时刻与截止时刻。客户端核对连接、订阅、战局和当前维度后，按服务端战局毫秒向上取整到秒。角色重接按新订阅和原截止时刻恢复。离开后清空，返回大厅或旁观其他场次不会显示。右上角维护提示与下方真实撤离进度可同时显示，主动撤离仍按原规则计算结果。

在仓库根目录准备同分辨率的干净基线，将下列 `base720` 换成该基线代号。每次使用新的试验代号。仅重连与场外隔离对照需要两个客户端。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE keep30 --baseline base720 --navigation depot --maintenance short
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE cap600 --baseline base720 --navigation depot --maintenance long
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE live30 --baseline base720 --maintenance cutoff
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE return30 --baseline base720 --pair rejoin --maintenance short
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE none30 --baseline base720
```

单客户端的短局和长局保留真实撤离读条，剩余角色由试验主机直接推进到截止。另设一条在线留场路线，角色停在出口外，逐刻走完 30 秒。由脚本读取两端的通知计数、首尾渲染值、重连值、撤离回执和场地回收结果。普通退出不能留下维护记录。

本轮自动结果如下。时间均取对应场次的服务端时钟，画面采样受帧率影响。

| 路线 | 核对结果 |
| --- | --- |
| 30 秒与 630 秒，1280×720 / 1920×1080 | 首次渲染分别显示 30 秒和 600 秒。原编号重试保持截止，另一编号、提前解除和低权限操作均未生效。实走出口与留场幸存者各有独立结果 |
| 在线留场 | 在出口外等到最后 50 毫秒的画面。在线和留场角色都在 30 秒时按生还结算，返回后提示清空 |
| 两人轮换与重接 | 第一位客户端先后收到两次通知，分别对应初次订阅和重接，恢复画面剩余 23.10 秒。第二位只收到本场首次通知。两位均有过场外见证，实际撤离分别在 13.90 秒和 12.55 秒完成，后者在断线期间完成。两局均解除维护并完成回收 |

服务端使用 [Brigadier 命令](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/MaintenanceCommands.java)，客户端使用[受当前连接约束的公告](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/MaintenanceNotice.java)。复跑需重建试验两端并重新启动，普通 JAR 不新增命令或通信。尚未在真实服务器安排停机，也未代替维护者确认提示的可读性。
