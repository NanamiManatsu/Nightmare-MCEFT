# MCEFT 开发目标清单

M1 已用模拟玩家验证物品在转移、撤离和重启后仍有唯一归属。M2 已在独立开发服接入单人整备。接下来要让两人从各自的仓库出发，完成一局，再带着结算结果进入下一局。

已确定的开发基线是 [Minecraft Java 版 1.21.1 与 NeoForge](decisions/001-minecraft-neoforge.md)。[六轮设计清单 #59](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/59) 已确定以下顺序。按[协作规则](../AGENTS.md)拆分或复用 Issue，进度以 Issue 原生 Status 为准。验收通过后勾选对应条目，附上 Issue 或 PR 链接。

## 从技术验证到长期游玩

| 阶段 | 玩家能完成什么 | 验收重点 |
| --- | --- | --- |
| [M3 双人技术验证 #103](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/103) | 两人从各自的整备档进同一局，交换背包，重启后把原包带入下一局 | 核对物品归属、按人结算、断线恢复、操作手感及不同场地的隔离。用合成档案和测试地图，Armory 可独立推进 |
| M4 首个可玩版本 | 在一张地图上分别以 PMC、SCAV 完成整备、入局、搜取、交战、撤离或失败结算 | 先验证[第一人称可见身体 #202](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/202)，再联调 Armory 持物。接入基础 AI、伤害、医疗和声音。两种结局都能继续下一次整备。局外经济先简化 |
| M5 长期游玩 | 用带出的物品交易、交任务、建设藏身处和培养角色 | 完整商人、跳蚤、任务、回保、技能成长和藏身处联调。核对离线推进、收支和跨局归属 |

M3 用固定用例提前检查 SCAV 转移与回保资格。完整回保流程留到 M5。各轮依据及待验证项见[系统总表](architecture/systems.md)。装备不足时仅留 1 点生命的例外仍待核实判定时点，见 [H11 所属研究 #64](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/64)。

## M3 验证顺序 · 先核对两条独立路径

[第六轮 #101](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/101) 汇总了工程边界、存档故障和整合包风险。已确认先从 A1 的两份整备档建局开始，B 的单人动作路线可独立推进。A2 验证场地复用和重连后，再安排双人连续两局。依据为[场地方案](decisions/008-raid-instances.md)、[共同提交方案](decisions/009-shared-storage.md)和[连续两局验收](architecture/raid-verification.md)。开发与联机验收分别记录。

- [x] **[A1 · 无客户端 #104](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/104)** 两份合成整备档在本地 SQLite 一起提交，生成两份参局和一个共享地面根。取消、重试、版本、唯一归属、入场结果和进程恢复已通过[自动化验证](../tests/raid-admission.md)。个人离场终态与跨局换手留到合流验收。
- [x] **[A2 · 隔离开发服 #107](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/107)** 同图两个预置维度通过[服务端验证](../tests/raid-fields.md)。同坐标门窗、物资、时钟、名单与声音订阅相互隔离。离线身体继续受击和撤离读秒，仅剩模拟哨兵时保留到截止。重登先到等候区，清场不通过则禁止复用。真实客户端和主项目隔离另验。
- [x] **[B · 单人路线 #109](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/109)** 一个隔离开发客户端按[固定路线](../tests/solo-movement.md)对比空手、持物和背包，检查开包停步、视点、低顶、侧倾、落脚、出口和负重分界。实体键鼠、主项目整合包与旁观效果单独验收。
- [ ] **A 与 B 合流。** 两人同局抢包、换手、满仓 PMC 撤离、重连和重启，下一局用原包返回。[两个开发客户端](../tests/raid-field-peers.md)已复跑连续两局、跨场隔离与[实际重连](../tests/raid-field-rejoin.md)。另测 SCAV 整理、失败与逐件回保、维护收局。[整合包副本](../tests/pack-check.md)已验证单客户端整备和按键恢复。[双人整合包](../tests/pack-peers.md)已验证同局换手、局内姓名和分场。[整合包重接](../tests/pack-rejoin.md)已交替验证留守主世界、接回和离线撤离。[随身导航](../tests/pack-paper.md)已在隔离入口检查三种携带状态和指南针。人工手测单独验收。
- [ ] **通过后再扩展。** 按匹配与 AI、Armory 实物联动、任务经济和成长逐项排期。首次 Armory 目录预览可以提前验证，不能生成库存。确定正式容量前先复测并发、存档迁移、备份恢复与整合包兼容性。

**暂停扩展的条件。** 出现物品丢失或复制、跨局可见、主项目资产变化、旧角色覆盖新场次或已确认结果无法恢复，优先修复并复测对应场景。实际玩法数值和正式上线另行决定。

## M4 前期 · 第一人称身体与持物

沿用 M3 的姿态、移动和自由观察，按[人物表现方案](design/character-presentation.md)和[系统边界](decisions/006-system-boundaries.md)安排。开发与实机验收跟踪在 [#202](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/202)，M3 继续按现有条件验收。

- [ ] **空手和穿戴。** 默认模型低头可见躯干、腿脚和实际穿戴装备。站立、行走、多档蹲下、卧倒、侧倾、侧滚和自由观察时，近眼部件不遮挡视线，其他人仍看到完整身体。
- [ ] **持物和持枪。** MCEFT 管理身体与镜头，Armory 提供持枪手臂动作。沿同一路线对照空手、使用物品、瞄准和换弹，检查手臂重复绘制、装备穿模、贴墙视野和动作进度。
- [ ] **恢复与兼容。** 核对开包、重连、资源重载、离场和 YSM 回退。视角和模型变化不修改碰撞、命中或消耗。基础动作通过后再细化贴地、握持与手指动画。

## 短期目标 · 跑通双人原型

### 搭建验证环境

- [ ] 依据[整合包接入决策](decisions/002-subproject.md)，先在独立的单服开发环境用合成物品验证双人场景和经济隔离。沿用[魔暗正式包 1.0.0 联调清单 #52](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/52)，在副本上核对实际加载、许可、入口及部署方式。

- [x] 在 [modules/](../modules/) 初始化工程，记录工具链和构建命令，使用本机缓存完成离线构建与开发服启停验证。[PR #12](https://github.com/NanamiManatsu/Nightmare-MCEFT/pull/12)
- [ ] 由另一位协作者在新环境克隆仓库，按工程说明完成首次构建并启动开发服务端，记录环境与结果。
- [x] 用固定 ID 准备甲乙两个档案、两个仓库及装有电池的背包，提供[重建并复跑快照的命令](../modules/README.md)。[Issue #19](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/19)
- [x] 在开发服加载[内置与外部 JSON 模板](../content/README.md)，验证修订查询、实例创建和错误配置隔离。[Issue #23](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/23)
- [x] 用内存库存执行背包换手，验证并发争抢和失败回滚。[Issue #25](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/25)
- [x] 原型使用[单进程原子存档](decisions/004-checkpoint.md)，一起提交物品归属与结算结果。[Issue #27](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/27) 重启后可按实例 ID 查询物品位置、父容器和最终归属。正式数据库另行评估。

### 验证物品转移与结算

[Issue #29](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/29) 已将[六个用例](research/01-inventory-raid.md)写成可重复运行的模拟测试。勾选表示原型自动化通过，详见[命令和结果](../tests/)。下列自动入仓只描述 M1 的旧行为。后续 PMC 撤离改为按原位保留装备，需单独验收。

- [x] **先撤离后掉线**。甲带包入局并放下，乙拾取后撤离，甲断线，服务端重启。按原始 ID 清点，背包和电池各一件，均归乙，电池仍在包内，甲的仓库没有副本。
- [x] **同时拾取**。甲乙基于同一容器版本争抢一件物品。仅一人成功，另一人刷新后看到空箱。
- [x] **嵌套转移失败**。分别尝试移入容量不足的容器、将背包放入自身子容器。两次操作均被拒绝，背包和内容物的位置与归属保持原样。
- [x] **提交后丢失响应**。乙撤离结算已提交，模拟回包丢失后重试。重试返回首次提交的结算结果，仓库只入账一次。
- [x] **提交前崩溃**。在物品变更与结算记录写入之间中断进程。重启后核对两者，要么都生效，要么都未生效。
- [x] **战局隔离**。同一地图开启两局，清空第一局的箱子后断线重连。第一局仍为空箱，第二局物资不变。

**待独立复核**　由另一位协作者按文档复跑六项测试，记录环境、提交版本和逐项结果。原型可先独立验证，无需等待客户端界面或正式数据库定型。

## 长期目标 · 完成联机玩法与上线验证

### 从模拟玩家到真实联机

- [x] 用独立开发服验证主动建档、仓库操作和网络同步。[Issue #31](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/31)
- [x] 接入三栏仓库预览、网格和首批原创模型。[Issue #33](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/33)
- [x] 验证胸挂、背包、安全箱装备与卸下回仓。[Issue #36](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/36)
- [ ] 跟踪拖拽、数量选择与后续交互验收。[M2 总清单](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/35)

- [ ] 补充双端安装清单，复核[多人持久化方案](decisions/009-shared-storage.md)。按[系统架构](architecture/)验证参局与未参局玩家并存、退出恢复及切服隔离。
- [ ] 按[玩法设计](design/raid-outcomes.md)验证留场重连、PMC 满仓撤离、SCAV 转移与出售、临时整理中断恢复、死亡与迷失回保差异和安全箱去勾。另测主动放弃按迷失、撤离与关局同刻成功、PMC 死亡后以 SCAV 加入原局的两份独立结算。
- [ ] 核对 199 与 200 经验、419 与 420 秒的四种组合，复测 SCAV 晚入场、重连、无勾上架和任务要求。对比迷失时随身、提前丢弃、丢后拾回和他人带出，确保符合条件且无人带出的物品必定返还一次。按实例排除任务已成功埋藏的投保装备，另测中断、拒绝与重启重放。
- [ ] 在 NeoForge 测试服用两个真实客户端复跑[背包与电池场景](../tests/README.md)。核对双方界面、服务端记录和重启后的仓库，确认结果一致。

### PvPvE 匹配与场次生命周期

按[匹配设计](design/matchmaking.md)逐步测试。入场时间依据与试验分组见[预研 06](research/06-scav-entry.md)。

- [ ] 验证常规战局 1 名真人 PMC、最长匹配 60 秒的暂定方案。测试满员提前开局、取消和 AI 补位。
- [ ] 对照 SCAV 加入已有战局与新开全 AI PMC 战局，统计并发建局、可操作时剩余时间、场次复用和无人实例峰值。开放和截止时点需按地图验证。
- [ ] 让真人与 AI PMC 在相同规则下搜索、转移物品并撤离。核对容量、负重和物品去向，检查重连与回收不重复生成物资。

### 玩家 SCAV 档案与成长

- [ ] 按[角色档案设计](design/scav-profile.md)验证外观和穿戴预览、取消匹配不刷新、两种身份同公式独立成长。参考[预研 07](research/07-scav-profile.md)，区分累计成长与本次撤离经验。
- [ ] 按[信誉规则](design/scav-profile.md)验证真人与 AI PMC 对应相同协助奖励、非正常生还保留行为奖励、合作双方各自入账、负信誉跨档和重试去重。用[预研 08](research/08-fence-standing.md)的样本对照委托、撤离递减和冷却。
- [ ] 用同一账号验证预览、取消排队、换身份、断线重连、局后整理和结算重试。核对物品、技能、信誉及下次可用时间。

### 从单场战局到连续游玩

- [ ] 准备一张可测试地图、一组可拾取物品和撤离条件。在 [content/](../content/) 记录配置与资源授权，用[校验工具](../tools/)检查无效引用和缺失资源。
- [ ] 让两名玩家完成整备、入局、搜索、交战、撤离或失败结算。按已确认的玩法规则核对双方仓库，再开一局验证带出物品可用、已失去的物品不会恢复。

### 从测试服到正式发布

- [ ] 由维护者确认并发人数、测试时长和性能目标。在测试服演练并发拾取、重连、重复结算和进程中断，记录延迟、失败次数及物品核对结果。
- [ ] 从指定提交生成发布包，列出客户端和服务端所需文件及版本。在测试服演练存档备份、升级和回滚，恢复后核对物品归属和结算记录。
- [ ] 由维护者安排正式部署。上线验证通过后，按[发布流程](../AGENTS.md#正式部署与热修)登记部署提交、产物和验证结果，更新[正式服发布说明](../RELEASE.md)及置顶更新日志。
