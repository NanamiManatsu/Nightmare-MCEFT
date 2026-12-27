# M3 B · 两套按键与输入回放

[任务 #114](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/114) · [单人路线](solo-movement.md) · [研究依据](https://github.com/NanamiManatsu/Nightmare-MCEFT/blob/def6bbec28d60ff04efb3b236c7fd826ae84e8b6/docs/research/36-control-review.md) · [衔接顺序](https://github.com/NanamiManatsu/Nightmare-MCEFT/blob/def6bbec28d60ff04efb3b236c7fd826ae84e8b6/docs/research/39-action-order.md)

## 复跑

在 `modules/` 下用 JDK 21。一次启动一个客户端，每次使用新的试验编号或省略编号。自动模式先中断一次，再按当前[路线清单](solo-movement.md)回放，退出后自行关闭。手动模式需要自行退出。

```powershell
.\gradlew.bat check
.\gradlew.bat runMotionClient -PmotionCheck=true
```

| 场合 | 方案 | 核对方法 |
| --- | --- | --- |
| 首次、恢复默认 | B | 默认 Q / E 按住，松开回正。物品操作键 Delete。试验中按 F10 恢复 B |
| 手动试走 | P | 运行上面第二条时去掉 `-PmotionCheck=true`。有本机副本时选 P。Q / E 点按切换，丢弃输入为左 Ctrl 加右键。F9 重新选择 P |
| 自动回放 | P → B → P | 平地单独核对 B 的按住和松开。换回 P 后再跑开包和按键冲突。每次进场重新选择测试方案 |
| 公开环境缺少副本 | B 或测试夹具 | 手动明确记录回退。无界面测试使用最小触发夹具，跳过本机对照。自动客户端拒绝以缺少 P 的结果冒充个人回放 |

F9、F10 是临时试验快捷键。退出试验恢复原版控制。自动回放在自己的新世界关闭主音量，只检查落脚事件和分发。不会更改系统音量或原有游戏设置。

## 本机输入与范围

- 随包方案来自[项目定义](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/ControlProfile.java)。本机在仓库忽略目录 `private/controls/` 保存两份副本及 `test-selection.json`，分别指定首次、恢复、手动和自动方案。[加载器](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/ControlFiles.java)只读取指定目录，校验文件、指纹、默认映射和标识集合。已有目录损坏会明确报错。切换只改变内存中的选项，不重写文件。
- 对照 80 个操作的主备组合及触发，核对 7 个轴的正负映射与反向标志、双击窗口和基础灵敏度。试验场只接管已接入的操作。保留完整本机原件，不将其他设备调校参数自动套到 MC。尚无正式改键界面。
- [分派器](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/ControlRouter.java)区分按下、持续开始与结束、松开、双击、取消。R 的同键双击窗口为 300 毫秒，C 没有此等待。按 C 轻滚不足一格也会消费 C。多项滚轮组合同时成立时，长组合优先，等长取最后按下的修饰键。切换焦点或方案清掉未完成组合，持有的按键须分别松开再按。
- 对战局持物和库存分别判断左 Ctrl 加右键。场内记录切瞄具意图，库存验证顶层悬停、鼠标命中和当前视图。模拟丢弃时不发送库存修改，留待战局合流接入地面归属。无枪械适配时不发生切瞄具或换弹。普通右键菜单、双击容器、背包与仓库之间的电池转移仍走原有回放。

## 时间记录

每次进场退出后保留 `build/motion-trials/case-<编号>/depot_<序号>-input.tsv`，仅本地使用。按单进程单调时钟记录相对毫秒。保存最近 16,384 行，首行计数注明省略量。日志不记录聊天内容、文本框或个人键位文件。

1. 看 `profile` 和 `focus`，确认试验走了预期方案和场景。只有场内记录设备边沿和滚轮。查看 `input` 的同一次按压编号、动作名、阶段和持续时间。
2. 同一次 C 的按下、松开、Duck、服务端首次 CROUCH 及目标姿态是不同时间点。低顶拒绝时仍可能收到 CROUCH。通过实际高度、目标和碰撞确认结果。服务器帧不能证明屏幕首次反馈的时刻。
3. 对照 `tick` 的 fine、lean、targetLean。当前沿用 #109 每刻处理轴的方式。逐帧采样、到位与主观快慢保留在 [#110](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/110)。多人场景不可把两台电脑的时钟直接相减。

## 2026-12-27 验证结果

Windows 11、JDK 21.0.1、Gradle 8.14、NeoForge 21.1.265 和 MC 1.21.1。`check` 通过，基础 271、入局 46、动作 38，共 355 项，无失败或跳过。普通 JAR 的 218 个条目中未发现试验场类、按键副本或轨迹。两份私有输入副本指纹不变。

- 首轮完成一次中断与九次撤离。增加指定物品的命中检查后，有一次启动在 NeoForge 引导窗口阶段退出，进程码为 −1073741819。新建的复测世界单独设置 `config/fml.toml` 中的 `earlyWindowControl = false` 后通过。尚未确定退出原因。
- 最后一轮同一客户端重新完成全程。10 份输入轨迹均以 P 开始。平地中切到 B，按住 Q 400 毫秒后松开回正，再选 P。左 Ctrl 加右键在场内产生切瞄具意图，在背包命中水瓶，库存版本保持且无待处理请求。实际电池往返时负重 930 → 750 → 930 克，电量 72%。
- 该轮 7 次单独松开 C 到内置服收到 CROUCH 的间隔为 38、40、43、36、42、40、49 毫秒。回放使用同一进程、固定回调阶段，无硬件或公网延时，不能外推个人手感。
- 尚未验收个人实操、物品掉地、武器执行、多人、正式整合包兼容及听感。没有在测试服或正式服部署。
