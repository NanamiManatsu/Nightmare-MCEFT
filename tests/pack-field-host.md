# M3 C28 · 主项目模组物品与跨维度返回

2026-12-27 · [试验 #182](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/182) · [存入回执 #183](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/183) · [人物隔离 C7](raid-player-boundary.md) · [专服中断 C26](raid-field-restart.md)

## 为什么要检查调用方的余量

主世界有模组通过 NeoForge 物品接口存取物品。即使玩家背包里看不见新物品，调用方仍可能收到“已全部收下”的结果。在 [C7 的两名合成玩家](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/BoundaryScenario.java)身上，先在主世界获取玩家接口和指向末影箱的标准容器包装，进入战局后再次使用。两组修复前的实测一致。一组是精简专服，另一组装有下述模组。

| 入口 | 尝试放入 | 模拟退回 / 实际退回 | 格内 / 能取出 | 修复后退回 / 格内 |
| --- | ---: | ---: | ---: | ---: |
| 主背包第 14 格 | 6 | 0 / 0 | 0 / 0 | 6 / 0 |
| 副手第 40 格 | 6 | 0 / 0 | 0 / 0 | 6 / 0 |
| 足部第 36 格 | 1 | 0 / 0 | 0 / 0 | 1 / 0 |
| 末影箱第 16 格 | 6 | 0 / 0 | 6 / 6 | 6 / 0 |

表中格号从 0 开始。标准包装先查能否放入，再调用写格方法。原来只拦截了最后写格，包装仍将全部数量记为收下。若调用者据此扣货，前三行会丢物。第四行能直接带入再取出。两者都在隔离环境中复现，未使用真实玩家物品。

- [玩家背包](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldInventoryMixin.java)在判断能否放入时就拒绝受控角色。[末影箱](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldEnderMixin.java)按对应容器实例限制存入、直接添加和写格。只有主世界档案恢复末影箱时短暂允许回填。
- [接口试验](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostTransfers.java)检查同一接口跨阶段使用和局内新获取两种情况。逐一比对模拟与实际余量、物品内容、槽内数量和取出结果。主世界角色和无关容器仍可正常收发，交还后先前的接口重新可用。
- [整合包对照](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostExtension.java)另用实际模组物品触发拾取，用两种原版定向传送和一次维度切换请求前往 `pastdimension:past`。局内三种请求都未改变维度和位置。局外玩家实际往返该维度，离场者同样可以往返。未激活审判任务，未模拟专用传送道具的权限、消耗或冷却。

## 如何复跑

Windows、JDK 21、Minecraft 1.21.1、NeoForge 21.1.265、Gradle 8.14、Python 3.11 以上。按[基线清单](pack-check.md)准备本地实例和缓存，设置 `JAVA_HOME` 和 `MCEFT_PACK_INSTANCE`。在仓库根目录执行，每组换一个未用过的代号。

```powershell
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE host28
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE active28 --cut active
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE settled28 --cut settled
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE death28 --cut death
```

[准备工具](../tools/check_field_host.py)先核对 19 个顶层模组的集合指纹，再按[同一份服务端清单](../tools/check_pack.py)选出 12 个，另复制 Hidden Names 服务端配置、农夫乐事与乡村乐事的通用配置。只操作 `modules/build/field-trials` 下的新目录，使用回环白名单、随机端口、合成档案。每次启动实际核对服务端注册的 12 个 ID 及目标维度。依赖和配置不随源码或普通 JAR 提交。

首次使用内存连接时，Hidden Names 和审判系统在登录阶段发送自定义包遭到拒绝。内存连接没有客户端协商阶段。[专服试验连接](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ProbePlayer.java)在这组试验中采用 NeoForge 的 GameTest 配置。消息仍经服务端检查，止于网络序列化前。此项不能证明真实客户端接收或第三方 UI 行为。

不传 `--cut` 时走正常断线、重启换人、重启复核三段。只有显式传入该选项才会在同步保存后中断本次创建的子进程，随后执行两次重启，见 [C26 中断条件](raid-field-restart.md)。不启动图形客户端。新增入口和物品限制都在开发试验内，需重建并重启试验服，未部署。

## 复核结果

| 试验世界 | 停止前的参局状态 | 结果 |
| --- | --- | --- |
| 正常离线 | 5000 毫秒断线 | 重新接回，10000 毫秒撤离 |
| active | 5000 毫秒，生命 14 | 恢复同一参局，10000 毫秒撤离 |
| settled | 10000 毫秒，已写入撤离结果 | 不再生成战局身体，保留原包和包内电池 |
| death | 5000 毫秒，已写入死亡结果 | 不再生成身体，只有已投保的电池待回保 |

四个世界、12 次启动全部完成。共 20 组受控接口和 26 组主世界接口检查通过。每组分别检查四类格子，局外副手保留原书。10 次场内拾取被拒，30 次场内传送被拒，局外往返成功 12 次。

- 另读八份压缩玩家档。1 号和 3 号的铁刀损耗分别为 13、15，自定义名匹配。潜影盒 0 号位的金合欢木椅分别为 1、3 把，1 号位留空，2 号位各有一件审判触发物。两人的末影箱保留蜂蜜脾与 6 / 8 份烤土豆片。1 号退出后新收的两个苹果没有被旧档覆盖。
- 四库逐一只读检查，均有四份 PMC 结果、零活跃参局、两场已回收、一单 5 币保费、一只原包和一块 72% 电池。主世界计分均为 100，模式余额为 15 和 20。无多余模组物品进入战局库，无完整性或外键错误。
- 准备工具拒绝越界代号、默认代号、已使用目录及变动的源包。精简开发服独立复跑 C7。交还前乙已断线的[同刻撤离](raid-field-departure.md)另行回归。

额外用整合包单客户端和个人键位复查 #150。第一次交还时主档校验通过，约 4 秒后再检查时水平角为 30.3°，预设为 30°，位置与计分一致。第二次在低顶通道停在 X 约 6.11 后超时。两次均未计作通过，日志不足以判断输入来源，保留原校验与手测项。这两次回放独立于上面的专服物品试验。

## 交还时复查站立空间

2026-12-29 · [#210](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/210) · [#211](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/211)

上述四条路线在 3 号进东场时都会执行 [C7 的贴墙与备用点失效检查](raid-player-boundary.md#原点和备用点都要检查)。在 `swapRoles.log` 或 `resumeCut.log` 中核对 `C7 both blocked`、`C7 shoulder wall` 和 `intersects=false`。仅双点不可用时会有一次 `host save deferred` 警告。3 号停留期间，1 号还可修改苹果数量并保存。两份玩家档、备份与主项目模组物品在清障重试和第二次重启后复核。这里的双点阻塞和进程中断位于不同阶段。

普通 `isolate` 分支还覆盖 [C30 双点受阻时注销与再次登录](raid-player-boundary.md#c30--双点受阻时注销与再次登录)。在 `isolate.log` 核对 `C30 withheld write`、`joined=false, position=none, book=Latest` 和 `ordinary save kept After`，再读两次重启结果。保留真实模组物品和末影箱核对，未启动图形客户端。

[C32 受阻时中断](raid-blocked-restart.md)通过 `--blocked` 与三个停服时机组合，检查双点堵塞时只拒绝受影响的玩家。

[C33 魔法状态和回程点](pack-field-effects.md)使用 `--effects` 加入魔法身份与动作限制，分别核对主世界和在局角色的访问记录、飞行状态、光环与回程数据。

## 未覆盖

整合包的 YSM 仍报告与基线一致的原生库错误 54，外部版本服务有时连接失败。运行时注册了模组 ID，并不证明模型已经同步。标准物品接口和原版容器之外，直接改写内部列表、模组私有能力、额外装备页、经济插件、实际使用自定义传送物品和模组特有存档都需另测。此组不能替代公网联机、真人操作与写盘期间断电。主服仍受[接入条件](../docs/architecture/raid-runtime.md#入口断线与返回)约束。
