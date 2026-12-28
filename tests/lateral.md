# M3 B · 侧步、卧姿侧滚与滑步

[任务 #120](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/120) · [按键方案](motion-input.md) · [预研 37](https://github.com/NanamiManatsu/Nightmare-MCEFT/blob/def6bbec28d60ff04efb3b236c7fd826ae84e8b6/docs/research/37-turning-posture.md) · [预研 39](https://github.com/NanamiManatsu/Nightmare-MCEFT/blob/def6bbec28d60ff04efb3b236c7fd826ae84e8b6/docs/research/39-action-order.md) · [复测项目](https://github.com/NanamiManatsu/Nightmare-MCEFT/blob/def6bbec28d60ff04efb3b236c7fd826ae84e8b6/tests/action-interactions.md)

[卧姿分段演示](slope-motion.md#卧姿与侧滚)把点 Q、再点 Q 回正和左 Alt 加 E 分开。下表仍包含直接从反向倾斜转入侧滚的检查。

## 手动复测

在 `modules/` 下使用 JDK 21 执行 `.\gradlew.bat runMotionClient`，F7 切到「侧向与滑步」，F6 进入。F8 结束。个人测试用 P。普通侧倾用 Q/E 点按，再按回正。恢复默认 B 后普通侧倾改为按住。两套的侧步均按住左 Alt 配 Q/E。左 Alt 配 A/D 仍用来细调侧倾。

| 操作 | 检查 |
| --- | --- |
| 起点保持静止，左 Alt 配 Q，松开其中任意一键 | 脚底左移，普通侧倾不叠加。松开回到起点。移动时再试，不能在停下来时突然补出侧步 |
| X 卧倒，静止点 Q 左倾，再按左 Alt 配 E | 从反向倾斜先收回再右滚。收倾时提前松开不能滚。重复测试中立和已右倾，观察脚底、镜头和回位 |
| 侧滚时轻点空格 | 仅回位，仍然卧倒。松开组合键再按 X 起身 |
| W 向东，左 Shift 开冲刺，接近左侧墙时轻点 C 后松 W | 速度逐刻下降，身高到最低。用 C 加向下滚轮重试。低姿仅请求起跑时降姿不应滑步 |
| 左侧贴墙再按左 Alt 配 Q | 拒绝贴墙侧步，保持位置和姿态。向前蹲过低顶，出通道后起身撤离 |

使用 `.\gradlew.bat check` 和 `.\gradlew.bat runMotionClient -PmotionCheck=true` 重放。每次只启动一个客户端。独立世界中查看 `depot_<序号>-input.tsv` 的 lane、side、tick 行。side 为移动完成后的阶段和位置。到达或结束的那一刻已经切到下一阶段。查实际距离应当取首个指令前的脚底坐标及最后一次移动后的脚底坐标。

## 依据、限制和试验值

下表采用维护者的本地样本，符号同预研 37。只把有直接证据的条件作为样本观察。

| 状态 | 样本依据 | [MC 试验处理](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/Lateral.java) |
| --- | --- | --- |
| 侧步 | S 283301 复查方向、空间和支撑。对照 D 14896，H 偏移 4124 为 0.333 秒，S 283565 在转入移动时读取 | 从完整侧步转走动用 7 个 50 毫秒刻回位。侧步最大 0.30 格，常规进出各 4 刻。只按实际走出的距离回位，回程被堵时留在安全点 |
| 卧姿倾斜与侧滚 | S 284903、284909、284915、287429、287441、287543、287549。侧滚和普通倾斜有独立检查体，同向和反向由不同分支处理。H 地面探测长度字段 0.50 | 卧姿停下才能倾斜。侧倾侧方探测 0.20 格。侧滚试用 0.50 格，6 刻，镜头最多 45°。检查头、中、脚三处支撑、移动扫过的区域和镜头。反向先回正，松键、开包、失焦或空格清除暂存 |
| 冲刺滑步 | S 265451 交给当前状态姿态差，S 287771 仅在负向调姿时记滑步并请求姿态零，S 287741 读取标志，S 287735 退出清理 | 已在冲刺才检测 C 或向下调姿。保留触发前一刻真实水平速度及方向，试用 8 刻线性减速，前墙、离地或界面打断后不继续推动。消耗按已有负重和姿态规则计算 |

除上述转移动作参数外，位移、滚转角和过渡时间均为试验场换算。没有用探测盒宽度推导原作动画距离。[规则测试](../modules/src/motionTest/java/io/github/nanamimanatsu/mceft/motion/LateralTest.java)覆盖双方案组合顺序、左右对照、反向时撤销、空间不足、缺支撑、受阻回位、冲刺准备与中断。实机路线走[内置服和键盘回调](../modules/src/depot/java/io/github/nanamimanatsu/depot/DepotSideCheck.java)，不自动操作桌面。

## 2026-12-27 结果

Windows 11、JDK 21.0.1、Gradle 8.14、Minecraft 1.21.1、NeoForge 21.1.265，独立世界关闭早期引导窗口。离线 check 通过普通 271 项、入场 46 项、移动 82 项。普通 JAR 共 218 条，未包含动作试验和个人按键数据。

一次中断恢复、十二轮路线全部完成。第五次进场使用 P。侧步从 Z 0.50 到 0.20 再回原位。卧倒左倾后请求右滚，先用 4 刻收倾，向右到 Z 1.00，镜头滚转到 45°。空格后回到 Z 0.50，仍为卧姿且未起跳。冲刺后在第 94–101 刻从 X 3.59 滑到 5.21，体力约从 65.339 降到 65.296。左墙挡住再次侧步，维持低姿通过通道，离开后起身。前墙、落差、回程受阻和取消暂存另由规则测试覆盖。

需要另验真人手感、现场音色、武器和第三人称动画、其他玩家占位以及正式实例。试验场不写入正常玩家存档。
