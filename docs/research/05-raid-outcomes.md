# 预研 05 · 重连、撤离转移与失败结算

2026-12-14 · [玩法规则与验收](../design/raid-outcomes.md) · [系统依赖](04-system-survey.md) · [研究单 #57](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/57)

2026-12-20 补充核对见[预研 26](26-raid-flow.md)。R12、R14 保留原服务端观察。新增客户端证据涉及部分转移的勾、行动经验的计入顺序和撤离临界值。

**证据范围**　沿用预研 04 的本地 SPT5 样本。服务端文件相对前缀为 `server-src/SPTarkov.Server.Core.`，数据文件相对前缀为 `SPT_Runtime/SPT_Data/`，中文表为 `database/locales/global/ch.json`。客户端声明来自 `dump.cs`，文本键来自 `stringliteral.json`。行号只对应本地快照。未运行参考游戏或模拟其联网服务。

## 连接与随身库存

| 位置 | 可以确认 | 不能据此断定 |
| --- | --- | --- |
| R1 · 客户端 555064–555117、329078–329094、248770–248789、248850–248856，文本键 86087–86103 | 有重连、主动离开、场次计时和战局已结束提示 | 无法证明断线角色留场多久，或倒计时边界如何裁决。MCEFT 由维护者指定留场至角色结算或关局 |
| R2 · `Models.Eft.Common.Tables/BotBaseInventory.cs` 29、45、76，`Services.InRaid/LocationLifecycleService.cs` 352–357、608–621，`Helpers.InRaid/InRaidHelper.cs` 59–70 | 装备、仓库、任务物品分开保存。启用物品保存时，PMC 从局后档案更新随身装备和局内任务物品两棵子树与快捷栏 | 普通装备更新没有在主仓逐件找格。不能由此推断所有特别奖励或额外结算都不需空间 |
| R3 · `Services.InRaid/LocationLifecycleService.cs` 487–502、530–535，`Generators.Bot/PlayerScavGenerator.cs` 95–112，`Helpers.Profile/InventoryHelper.cs` 724–758、861–881 | SCAV 有独立档案，新角色移除 PMC 专用容器。物品可按来源和去向跨库存移动并携带子物品 | 不能由独立档案推断断线后是否允许续办，或何时销毁未移交物品 |

## 转移、出售与整理栏

| 位置 | 可以确认 | 设计影响 |
| --- | --- | --- |
| R4 · 客户端 555398–555450、555517–555566，文本键 17791、17803，中文表 24268–24269、25796 | SCAV 转移页有关闭拦截和全部出售入口。确认出售针对未转移部分，结束转移另有无法返回提示 | 分开处理出售与确认放弃。声明不能证明拒绝出售会立即销毁，也不能单凭本地化文本重建弹窗顺序 |
| R5 · `Controllers/TradeController.cs` 185–208、217–246、387–403 | 从 SCAV 库存选出可售物品，按子树计价并移除。正额款项以商人邮件附件发给玩家，调用传入有效期 72 小时 | 已转给 PMC 的物品不再属于出售来源。MCEFT 的收款方式和期限仍待选定 |
| R6 · `Helpers.Profile/InventoryHelper.cs` 91–92、297–353、790–793，`Controllers/InventoryController.cs` 395，`Services.Commerce/PaymentService.cs` 200，`Helpers.Commerce/TradeHelper.cs` 159 | 主仓放不下时，允许使用整理栏的调用可继续找位置。不同入口传入不同选项 | 没有证据表明所有物品移动都自动溢出。要区分玩家没有选择转移的物品和已转移但放不下的物品 |
| R7 · 客户端 452770–452799、544445–544498、558733–558818，中文表 24554–24556、25328 | 整理栏有显示、尝试移出全部、出售、关闭和转移失败后手动处理的提示 | 不能由方法名证明所有页面都被锁定。强制弹出、非空时禁止切页、整理或销毁后解除，是本项目规则。未给临时仓设定固定尺寸 |

## 死亡、迷失、安全箱与回保

| 位置 | 观察及限制 |
| --- | --- |
| R8 · `Extensions/EndRaidResultExtensions.cs` 9–14、21–34，`Services.InRaid/LocationLifecycleService.cs` 615–621、664–680 | 参考服务端将死亡、迷失和主动离开归入同一失败判断。物品保存开启时，失败处理会移除应丢失的物品并单独清除安全箱内部标记。普通网络断开不能据此视作主动离开 |
| R9 · `Helpers.InRaid/InRaidHelper.cs` 63–100、129–190，`Extensions/ItemExtensions.cs` 534–557，`configs/lostondeath.json` 17–21、`configs/inraid.json` 34–35 | 本地配置不丢安全箱，未启用全局保勾或箱内保勾。安全箱专门的清理步骤会沿父子关系遍历各层后代，清除已有的局内找到标记。不能只看前面的通用去勾配置 |
| R10 · `Models.Eft.Common/LocationBase.cs` 771，`database/locations/bigmap/base.json` 11354、`database/locations/laboratory/base.json` 6528，`Controllers/InsuranceController.cs` 430–449、458–480、488–510 | 两个地图样本的保险字段分别为开、关。发信前对特定禁回保地图有清空返还物品的分支。可确认地图会影响返还，无法证明对每张地图都在死亡当刻拦截 |
| R11 · 客户端 315101、324780，`Services.InRaid/LocationLifecycleService.cs` 664–665、935–945，`Models.Eft.Match/EndLocalRaidRequestData.cs` 50–61 | 服务端接收已投保遗失物清单，保险入口在通用失败判断之前。客户端声明没有展示如何按结局筛选清单。无法单凭服务端分辨迷失时随身与提前丢弃的保单。维护者实测确认，迷失前已丢弃的投保物品仍可回保，迷失时仍随身的物品不回保 |

**2026-12-15 维护者补充**　任务埋藏成功的投保装备不回保。该规则来自项目决定。以上样本不足以确定埋藏提交时机。按[结算设计](../design/raid-outcomes.md)对照普通丢弃、埋藏中断及已确认接收三种去向。

**落地时优先验证**　把死亡与迷失、可回保与禁回保交叉成四组，分别核对仍随身、提前丢弃、丢后拾回、已被其他人带出的投保物品和箱内带勾物品。即使参考实现把失败归为一组，MCEFT 也必须记录具体原因，避免仅凭“失败”决定回保。

## 临时 SCAV 身份下的带勾与回保讨论

下表记录本地样本。维护者已确认允许无勾上架、保留匆匆逃离及迷失前丢弃物品的回保资格。项目采用 200 经验或 420 秒的正常生还条件，SCAV 从开局计时。多人模式保证返还符合条件且无人带出的物品。以上组合与计时规则由维护者确认，等待与保管时长见[第四轮定案](../design/quests-mail.md)。用同一账号的 SCAV 拾回 PMC 遗失的背包时，需要区分物品来源、当前持有者和原投保人。

| 问题 | 静态证据与局限 |
| --- | --- |
| R12 · 带勾和无勾物品混堆 | `Controllers/InventoryController.cs` 806–836、851–885 的整堆合并只在两堆都带勾时保留勾，拆分继承原标记。744–796 的部分转移走不同路径，未能证明两者结果相同 |
| R13 · 制作、购买和任务 | `Controllers/HideoutController.cs` 637–659 的制作产物可带勾，返还工具保留原标记。`configs/trader.json` 94 和 `configs/ragfair.json` 311 的购买默认无勾。`database/templates/quests.json` 1111–1116、3975–3980 有要求和不要求带勾的两种上交条件。`database/globals.json` 12911 关闭了跳蚤市场只允许带勾物品上架的限制，不能推断所有物品都可出售 |
| R14 · 匆匆逃离 | `Extensions/EndRaidResultExtensions.cs` 9–34 将匆匆逃离与正常生还、死亡分开。`Services.InRaid/LocationLifecycleService.cs` 315–317、490–497、615–621 与 `Helpers.InRaid/InRaidHelper.cs` 59–100 支持普通物品带出但去勾。`database/globals.json` 16237–16239 的样本为 200 经验和 420 秒。仅凭这两个配置字段不能证明参考端采用何种组合、SCAV 的计时起点或自带物品首次去勾的时点 |
| R15 · 背包被捡起或带出 | 中文表 22805、25150、25177 将能否返还与他人成功带出关联。`Services.Commerce/InsuranceService.cs` 176–217 按遗失物实例 ID 查保单。包与内容物要逐件核对。未发现同一账号换角色后的特别判定依据 |
| R16 · 主动丢弃和单机模拟 | `database/globals.json` 11601 未设置仅死亡时处理保险，结合 R11 可以推测存活时也可能处理遗失物，不能证明每次主动丢弃必定符合条件。`configs/insurance.json` 2–12 和 `Controllers/InsuranceController.cs` 112、519–538 有单机模拟拾取与概率判定，本项目多人环境按实际带出记录判定，取消这层随机损失 |
