# M3 收尾 · 装备、地图和动作显示

2026-12-28 · [#185](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/185) · [M3 清单](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/103) · [整备交互](pack-inventory.md) · [纸图与指南针](pack-paper.md)

局外打开整备，右边是个人仓库。转运仓按 Tab 先看装备，[手动试走](manual-field.md)可在本人已打开的随身容器中拖放，局内不显示个人仓库。按地图页签时检查当前携带的地图。单人动作练习场仍有供重量往返测试的样例物品栏，和联机转运仓分开。

## 布局如何核对

依据为维护者提供的 2560×1600 截图和本地 SPT5 样本。表内编号用于查对应预制件层级，D 为[声明索引](motion-input.md)的行号。层级能确认组件与锚点。运行时哪些按钮可用、图标原图与精确颜色不能仅从节点名推断。绘图、字体缓存和交互实现均在本仓库维护。

| 对象 | 观察 | 本次选择 |
| --- | --- | --- |
| 装备首行 | InventoryScreen-14290 的 14459、14409、14123、17699、19420、20723、21034。截图中耳机和胸挂标题同高 | [布局](../modules/src/main/java/io/github/nanamimanatsu/mceft/StashLayout.java)按 1920 逻辑宽，16∶9 高 1080，16∶10 高 1200。标题 Y 147，槽宽 128，装备区三列相距 184。网格单元边长 63 |
| 两种场景 | 14264、15355、14302、15835、14276、15867，D 545311–545588、545741–545857 | 局外九个页签、十列仓库和底栏。局内保留装备、健康、技能、地图、任务及快捷位。局内五项是本项目取舍。未接通的功能不能发指令，缺失的生存数值显示横线 |
| 菜单与详情 | ItemContextMenu-10302 的 9525、10831，Grid_Window_Template-1973 的 1911，ItemInfoWindowTemplate-2021 的 2349、1938、1849、2246、1852、1874、2363、2234 | 菜单宽 137、行高 20，丢弃前有分隔。详情默认宽 800、最小宽 749，标题可拖动，边缘可缩放。只开放有实现的动作。双击同一件物品的间隔最多 300 毫秒，容器优先打开内部格子 |
| 纸图 | 14283、14236、14148、14402、14568、14369、14305、14331、14399 | 左下角缩放，拖动或滚轮调整，裁切到地图范围。沿用转运仓本地静态图。没带图和带错图均不开放。指南针绑定在 4 号位时松键切换 |
| 姿态与耐力 | D 522241–522245、522311–522347、522982–523020、427481。姿态、步速、身体和手部有分开的字段。globals.json 的 HandsCapacity、HandsRestoration 为 80、2.1 | [原创轮廓](../modules/src/motion/java/io/github/nanamimanatsu/mceft/StanceGlyph.java)七档加卧姿，站姿两脚分开，低姿后膝落地。横向分段是速度，细蓝条表示手部，粗绿条表示身体。配色、尺寸和低值提示是本项目选择 |

[容器布局测试](../modules/src/test/java/io/github/nanamimanatsu/mceft/StashTest.java)按截图中的高度对照标题 Y。未装备时保留装备槽，隐藏内部网格。已装备的容器即使没有物品也保留实际容量。

| 样本 | 胸挂 | 口袋 | 背包 | 安全箱 |
| --- | ---: | ---: | ---: | ---: |
| 空装备 | 147 | 317 | 490 | 660 |
| 五行背包 | 147 | 317 | 490 | 852 |
| 双排胸挂 | 147 | 455 | 628 | 798 |
| 双排胸挂和五行背包 | 147 | 455 | 628 | 990 |

当前样例胸挂最高两格，帆布背包主区 4×3、侧袋 1×2，安全箱 3×3。实机穿戴这三件时安全箱标题 Y 为 726。不同容量按模板排列，不补虚构的格子。装备重量只累计穿戴根和其下的内容物。

## 数据与边界

- [随身视图](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/CarriedGear.java)按战局、参局者、收据与随身根校验，身份绑定或版本变化时只发本人。客户端拒绝旧会话、重复版本及无根物品，离场清空。没有仓库主格、他人装备或地面战利品。局内能查看、开容器，不能通过这一页改库存。
- [动作显示](../modules/src/motion/java/io/github/nanamimanatsu/mceft/TrailHud.java)读取服务端的当前值和上限。身体按角色耐力等级计算。手部沿用翻越与攀爬的消耗，基础上限 80 点，等待 2 个游戏刻后每秒恢复 2.1 点，按每秒 20 刻计算。手部技能加成、持枪瞄准消耗和屏息仍需[人物与 Armory 联调](../docs/design/action-interactions.md)，走路或冲刺不会替代瞄准扣费。
- 原版血量、饥饿、准星、快捷栏等与冲突的 YSM 层仅在接管期间隐藏。开包时收起姿态与耐力，资源重载后重建，返回主世界交还原图层。单人练习场的坐标和动作数据随 F3 显示。普通地图测试维持原有提示。
- 试验通信版本从 5 升至 6。重新构建、重启两端试验环境。日常整备界面只需更新客户端，整备协议、档案、按键文件和物品容量保持不变。普通构建不包含独立试验场。

## 复跑

Windows，JDK 21，Minecraft 1.21.1，NeoForge 21.1.265，魔暗正式包 1.0.0 的隔离副本。按[副本准备](pack-check.md)设置环境和游戏依赖。每个代号使用一次，各命令串行执行。局内使用个人测试键位。所有回放只向当前客户端注入事件。

```powershell
Set-Location modules
$env:MCEFT_TEST_OPENAL = 'true'
.\gradlew.bat --offline test --rerun admissionTest --rerun motionTest --rerun peerTest --rerun check jar
.\gradlew.bat --offline runMotionClient -PmotionCase=meters01 -PmotionCheck=true
Set-Location ..
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE clean1600 --size 2560x1600
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE gear1600 --size 2560x1600 --baseline clean1600 --inventory
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE nav1600 --size 2560x1600 --baseline clean1600 --navigation depot --editors
```

- 720p 和 1080p 需分别创建同分辨率基线。用 `--equipped` 替代 `--inventory` 跑[满仓和拖出](pack-equipment.md)。`--navigation wrong` 与 `--navigation bare` 分别检查错图和没带图。正确图可加 `--jump`。按[编辑器测试](pack-editors.md)准备好本地库后再加 `--recordings`，旧航点按[导航测试](pack-navigation.md)使用 `--revisit`。
- 动作目录看 `route.ok`、`AIR.tsv`、`climb.png` 与 `prone.png`。检查 `hands`、`hands_capacity`、`stamina`、`stamina_capacity`。整备目录看 `inventory.tsv` 和 15 张交互截图。局内看 `paper.tsv`、`layers.tsv` 与 `meters.tsv`。入场、开包、撤离读秒、回到主世界四帧核对耐力条像素，检查退出后没有残留。原始运行档、个人按键和画面只留在本地。

## 2026-12-28 单客户端验证

- JDK 21.0.1，主模块 278 项、建局 158 项、动作 88 项、战局 29 项，共 553 项通过，无跳过。启用本地 OpenAL 测试。普通包通过 `verifyModJar`，包含装备页，不含试验用姿态、场地与联机回放类。新增的耐力单测首轮漏了移动后的接地回调，按实际每刻顺序补齐后通过。
- 动作练习场 `ui185d` 的 12 条路线都结束。AIR 第 86 刻翻越后手部 75/80，第 109 刻攀爬时 69.205/80，身体为 49.2725/126.5。第 214 刻手部回满。其他 11 条路线手部保持 80。各刻均在各自上限内。首次撤离倒计时取图有两次错过首帧，预热文字后两次跑完，未放宽时序断言。
- 整备 `p185e`、`p185f2`、`p185g` 分别为 2560×1600、1280×720、1920×1080，各通过 69 步，包括拖动和缩放详情、容器双击、拆分、使用和装备组合。存档从版本 6 到 30，六件原物的身份和数量均与回放一致。`p185h` 在 720p 通过装备拖出、嵌套和满仓回放。
- 转运仓的 `s185i` 没带图和指南针，930 克。`s185h` 带错图，1081 克，有指南针但不能打开地图。`s185k` 带正确图和指南针，1081 克，松开 4 能开关 090°。`s185l` 在 2560×1600 复测，入场手部为 285 像素，身体为 136 像素，读秒时分别为 285 和 181 像素。四次均经过编辑器检查、重载、撤离和返回。入场、撤离时能读到两条耐力，装备页和返回主世界时均为 0 像素。720p 正确图还通过跳跃、旧航点和本地录音加载检查。副本静音，不作为听感验收。
- 回放早期曾出现返回视角偏差和连续步骤取到同一帧。现在等绘制完成后再检查不同的图像。720p 有一次未命中详情标题，补充诊断后复跑通过，未确定最初原因。一次带录音重载在 Axiom 的字体库触发断言，另有失焦或等待超时。相同组合在 `s185k` 通过，不能据此宣称已修复外部模组或消除所有不稳定因素。
- 本次只测隔离环境的一个客户端。真人操作、双人画面对照、服务器扩展、正式部署和维护者审美验收不在通过范围。本页记录的版本只反映预置指南针，后续分配、关包使用与协议更新见 [#186 快捷栏](quick-slots.md)。
