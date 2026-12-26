# 34 · 在现有服务器上开两局，哪些状态会串在一起

2026-12-26 · [第六轮 #101](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/101) · [场次方案](../architecture/raid-runtime.md) · [存档试验](35-shared-storage.md)

**同一张地图开两局，甲在第一局开门，乙在第二局听到了什么？** 现有试走逻辑无法表达这个对照。同名路线在同一个测试时钟里只建一份，即使把两人传送到不同地点，门窗采样、声音订阅和出口进度也需要按场次重新分组。

## 在哪里核对

- 项目以 [5d5b0ff](https://github.com/NanamiManatsu/Nightmare-MCEFT/tree/5d5b0ffa8ce0b651270d4807a9e7ef11fba2d28c) 为基线。下列源码链接方便找入口，行号以该版本为准。另查前五轮的研究记录与工作分支，版本见[系统总表](../architecture/systems.md)。只读对照独立 Armory 的本地提交 `a640d29a60c9`，不要求访问另一仓库才能理解结论。
- Minecraft 1.21.1、NeoForge 21.1.265、Java 21 目标。核对本地 NeoForm `1.21.1-20240808.144430` 的 patchUserDev 源码输出与对应 NeoForge 源码包，SHA-256 前 16 位分别为 `3947cc9e2aa33b39`、`f38638f235c1c645`。以下平台类名和行号供同环境复核，未将源码入库。
- 参考行为另看维护者提供的 SPT5 本地服务端。LocationLifecycleService 64–89、300–377 在开局时按会话取档和生成物资，结束时分角色处理结果并保存。SaveServer 65–75、221–245 遍历档案、按会话加锁并写个人文件。两个文件 SHA-256 前 12 位为 `53d466358475`、`46f8a44a3952`。这些路径说明了保存时机，无法证明多名真人、共享地面和市场的一次提交能靠逐档保存完成。也不能把其中的局内外全局刷新间隔切换照搬到多人服。

## 现有代码能承担什么

| 入口 | 直接观察 | 对工程的影响 |
| --- | --- | --- |
| [Mceft](../../modules/src/main/java/io/github/nanamimanatsu/mceft/Mceft.java) 的 register、subscribe、syncEnvironment | 整备注册版本 3，地图与环境为版本 1，通道可选。试走依赖整备会话、连接和在线角色，先处理截止时刻的出口再发末次校时 | 握手、界面、参局三者分开。保留末帧判定顺序，不能把界面会话当作角色寿命 |
| [EnvironmentRounds](../../modules/src/main/java/io/github/nanamimanatsu/mceft/environment/EnvironmentRounds.java) 60–113、[MapTrials](../../modules/src/main/java/io/github/nanamimanatsu/mceft/MapTrials.java) 17–53 | 一份 current、固定 1,800 秒示例预报、按玩家保存订阅。路线按名称查找，到期一起清空 | 两个地图名也可能共用时钟。正式局要能独立开关、暂停和恢复。同名模板可并存 |
| [MapTrial](../../modules/src/main/java/io/github/nanamimanatsu/mceft/MapTrial.java) 75–163、[MapCourse](../../modules/src/main/java/io/github/nanamimanatsu/mceft/environment/MapCourse.java) 34–95 | 按在线访问者取脚底。失去连接或维度不符时清理访问、打断读秒。门窗按路线最多每 250 毫秒取样一次，实际落脚按听者发包 | 已有可用的接触面和听者路径。正式规则要求[断线仍合格者继续撤离](../design/raid-exits.md#已确认的撤离规则)，须改用留场角色。门窗取样也不能依赖某个在线听者 |
| [编辑器](../../modules/map-editor.md)、[MapLayout](../../modules/src/main/java/io/github/nanamimanatsu/mceft/environment/MapLayout.java) 20–108、[MapChannel](../../modules/src/main/java/io/github/nanamimanatsu/mceft/MapChannel.java) 46–62 | 图中存维度、绝对选区和分组。现有约束为 128 个选区、65,536 字节 JSON。普通路线通过 forPlayers 移除所有 MARKER。loot、ai、surface 已能标注 | 复用服务端标记和个人裁剪。仍需地图实体模板、版本、每局刷新批次。编辑器保存不会复制建筑或创建新世界 |
| [整备](../../modules/src/main/java/io/github/nanamimanatsu/mceft/storage/StashService.java) 34–107、[战局原型](../../modules/src/main/java/io/github/nanamimanatsu/mceft/storage/RaidStore.java) 74–126 | 前者按单人档列举实例并要求没有参局，后者的 ENTER 已要求存在参局。两边请求重试语义不同 | 缺少从两份整备档到共享场次的正式入局提交。不能把整备枚举直接用作多人回包 |
| [InventorySnapshot](../../modules/src/main/java/io/github/nanamimanatsu/mceft/domain/InventorySnapshot.java) 85–125、[根类型](../../modules/src/main/java/io/github/nanamimanatsu/mceft/domain/InventoryRoot.java)、[撤离](../../modules/src/main/java/io/github/nanamimanatsu/mceft/domain/Inventory.java) 111–139 | 玩家 ID 在档案集合内唯一。随身根必须对应活动参局。现有根只有仓库、参局随身和地面。撤离尝试把顶层物品放进主仓 | 同一玩家的 PMC 和 SCAV 不能简单复制成两个同玩家档案。应保留账号，增加角色归属和参局引用。结束前将随身物品转到合法的持久根 |

## 平台边界与推论

1. **加载地图。** MinecraftServer.createLevels 356–426 读取 LevelStem 并按维度键建立 ServerLevel。非主世界使用 DerivedLevelData，后者 34–40、68–69、134–135 从共享数据读取时刻、雨态和游戏规则。结合[数据包注册表](https://docs.neoforged.net/docs/1.21.1/concepts/registries/)，首轮可预定义有限数量的场地，复用时清理场内状态。尚未证明热增删维度可兼容当前整合包。即便使用不同维度，各局时钟、天气和边界仍须单独设计。
2. **离线角色。** PlayerList.remove 360–384 触发登出事件并保存、移除玩家。ServerLevel.tick 387–392 看到无玩家且没有强加载区块时，有一段受 300 tick 条件控制的实体更新路径。不能假定退出后玩家实体还在，也不能用该条件推断整局冻结或自动卸载。TicketController 21–67 与 ForcedChunkManager 87–162 区分普通及持续更新的票据，持久票据可在加载时恢复。留场必须同时验证角色模拟、附近区块、AI 和票据清理。
3. **保存范围。** [Saved Data](https://docs.neoforged.net/docs/1.21.1/datastorage/saveddata/) 依附于维度，变更需标脏。跨维度可由主世界持有索引。其生命周期没有把原版区块、玩家存档和独立经济库绑定为一笔交易。建议让场内方块、实体按已提交状态重建，禁止同一份战利品再以可拾取的原版掉落实物保存。
4. **发给谁。** PacketDistributor 50–113 同时提供单人、附近、维度及追踪范围发送。距离和追踪只适合筛选候选听者。仍须逐人检查战局和权限。按[网络文档](https://docs.neoforged.net/docs/1.21.1/networking/payload/)，处理默认在主线程，发往服务器小于 32 KiB，发往客户端最多 1 MiB。按编码后的实际字节检查，给协议头留余量。现有[整备视图](../architecture/m2-stash.md)的字符限制不能直接当字节预算。
5. **独立枪械。** Armory 的 mceft-boundary 与 inventory-sync 研究支持先查目录、再查已授权视图。图鉴预览不得调用会新建档案的 enter。只知道当前一发和剩余数字，无法还原混装弹匣的后续顺序。观察者只取表现需要的事件。接入方案须另测中断和重连，未发现已可用于本项目的完整联机接入。

## 一个容易漏掉的时序问题

ServerPlayer.addAdditionalSaveData 417 会保存当前维度。PlayerDataStorage.save 33–42 在文件替换后才发保存通知。PlayerList.placeNewPlayer 152–166 按加载结果选服内维度，188 行起发登录消息，230–231 行发送场地信息并加入角色，272 行才触发登录事件。于是，甲在场地一掉线，甲已死亡后该场地分给乙，甲重登时仅在登录事件里把他传走就有可能太迟。若维度缺失，观测到的是回主世界的分支，不能据此保证返回坐标正确。

有个更早的读档通知也值得区分。PlayerDataStorage.load 74–85 先读主档，失败后尝试旧档，加载角色后发出 LoadFromFile，随后返回存档标签。PlayerEvent.LoadFromFile 303–335 提供玩家、目录和账号标识，未直接提供替换返回标签的接口。PlayerList 152–166 随后仍用返回标签中的 Dimension 选维度。仅在这个通知中改玩家对象的维度，无法保证后面的选择跟着改变。MinecraftServer 571–576、929 的保存路径也会写玩家档，只处理退出会漏掉在线保存。

[配置任务](https://docs.neoforged.net/docs/1.21.1/networking/configuration-tasks/)可以在加入前确认通道与客户端能力，不能仅靠它假设已改写玩家存档。建议先在隔离副本证明返回地点在保存和首次入世前都受控，检查自动保存、断线、重启、旧档回读和维度复用。若做不到，停止主服共用场地接入，保留独立开发服验证。不能以“进服后很快传走”作为隔离通过标准。

整合包快照、实体按键与可见范围的复测见[第六轮验收](../architecture/raid-verification.md)。以上是静态观察和设计推论，未启动客户端、服务器或编辑正式世界。
