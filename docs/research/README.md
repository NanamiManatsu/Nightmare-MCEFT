# 技术预研

**人物动作补查**　[36 · 随包键位与个人方案](36-control-review.md) · [37 · 转向、卧倒与侧向动作](37-turning-posture.md) · [38 · 跳跃、跨越及落地](38-traversal.md) · [39 · 开包、松键与侧向动作](39-action-order.md) · [接入顺序与复核方法](../design/action-interactions.md)

**第五轮专题**　[31 · 等级、任务线、图鉴与成就](31-character-progress.md) · [角色进度规则](../design/progression.md)

**技能与负重**　[32 · 训练效率和成长来源](32-skill-growth.md) · [体力疲劳和技能递减](32-skill-growth.md#两种疲劳的作用方向不同) · [技能训练规则](../design/skill-growth.md)

**协作与档案**　[33 · 小队共享、转生与档案迁移](33-social-seasons.md) · [社交与赛季规则](../design/social-seasons.md)

**第四轮专题**　[27 · 物品状态、装备预设与仓库整理](27-stash-rules.md) · [本服定案与 Armory 联动](../design/stash-rules.md)

**商人与玩家交易**　[28 · 商人报价、跳蚤市场与信誉](28-trade.md) · [模拟买家的定价与分批](28-trade.md#模拟买家如何决定购买) · [本服交易设计](../design/trade.md)

**任务与收件**　[29 · 任务交付、回保与邮件领取](29-quests-mail.md) · [货款与退货期限](29-quests-mail.md#货款退货与任务附件) · [本服交付与领取规则](../design/quests-mail.md)

**藏身处与经济**　[30 · 建设、生产与小服收支](30-hideout.md) · [模拟成交与未售库存](30-hideout.md#模拟买家能否长期买走产物) · [本服藏身处规则](../design/hideout.md)

**第三轮专题**　[15 · 声音管线、房间与耳机混音](15-audio-pipeline.md) · [21 · 关包声、双耳定位与战局近聊](21-listener-feedback.md) · [战局声音与听觉](../design/raid-audio.md) · [声音管线决策](../decisions/007-audio-pipeline.md) · [独立静音验证](../../tests/README.md)

**场次环境**　[22 · 选图时段、并行战局预报与特殊地图](22-raid-weather.md)

**战局物资**　[24 · 战局物资、搜索进度与丢弃限制](24-raid-loot.md) · [多人规则与验收](../design/raid-loot.md)

**战局 AI**　[25 · 刷新、搜刮、撤离与回保](25-ai-roles.md) · [角色范围与物品归属定案](../design/raid-ai.md)

**入局和结算**　[26 · 从组队到结算，哪些状态可以沿用](26-raid-flow.md) · [本服流程定案](../design/raid-flow.md)

**第二轮专题**　[13 · 部位失效、动作限制与局后恢复](13-body-health.md) · [14 · 伤势联动、体力疲劳与资源归零](14-injuries-survival.md) · [身体与生存设计](../design/character-health.md)

**环境声对照**　[16 · 场次时钟、天气与听者环境声](16-environment-audio.md) · [木屋与室外对照试听](../../modules/README.md)

**出生与撤离**　[17 · 个人撤离与房间边界](17-map-exits.md) · [23 · 玩家出生与撤离资格](23-spawn-and-exits.md) · [撤离规则与验收](../design/raid-exits.md) · [路线测试](../../tests/README.md)

**房间听感**　[18 · 门窗、破损与室外声传入](18-room-portals.md) · [标注和试走](../../modules/map-editor.md)

**移动声音**　[19 · 实际接触、传播与本地录音](19-steps-and-recordings.md) · [试走验证](../../tests/README.md#实际脚步与本地采样)

记录可复核的观察、来源位置和待验证问题。区分参考工程的行为与本项目的设计建议。

[12 · 自由观察、镜头起伏与转头同步](12-freelook-camera.md) · [分视角动画与验收](../design/character-presentation.md)

[11 · 技能、负重与身体体力](11-skills-load-stamina.md) · [属性与成长设计](../design/character-attributes.md)

[10 · 移动惯性与姿态衔接](10-inertia-posture.md) · [过渡动作与验收场景](../design/player-motion.md)

[09 · 人物改键、速度上限与姿态](09-motion-controls.md) · [第一轮人物设计](../design/player-motion.md)

[08 · Fence 信誉从哪里来](08-fence-standing.md) · [多来源信誉与验收](../design/scav-profile.md)

[07 · 玩家 SCAV 的档案与信誉](07-scav-profile.md) · [成长与冷却讨论稿](../design/scav-profile.md)

[06 · 玩家 SCAV 何时能加入已有战局](06-scav-entry.md) · [匹配设计](../design/matchmaking.md)

[05 · 重连、撤离转移与失败结算](05-raid-outcomes.md) · [玩法规则](../design/raid-outcomes.md)

**第六轮工程研究**　[34 · 场次、平台与登录边界](34-runtime-boundaries.md) · [35 · 背包换手和中断恢复试验](35-shared-storage.md) · [两局验收](../architecture/raid-verification.md)

**全局入口**　[04 · 从玩家输入到第二局的系统依赖](04-system-survey.md) · [系统总表与开发顺序](../architecture/systems.md)

- [01 · 物品、战局与档案](01-inventory-raid.md)
- [02 · 物品实例、网格与玩家档案](02-item-model.md) · [M1 模型与验收](../architecture/m1-inventory.md)
- [03 · TaCZ 方块美术与多视角渲染](03-armory-rendering.md) · [Armory 原型验收](../design/firearms.md)
