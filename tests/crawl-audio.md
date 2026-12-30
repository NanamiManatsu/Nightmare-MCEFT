# M3 · 爬行、滑步与平地急停

2026-12-29 · [#194](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/194) · [#195](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/195) · [听感跟踪 #81](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/81) · [声音约定](../docs/research/19-steps-and-recordings.md)

## 复现与改动

- 单人 CRAWL 身体高 0.60 格，爬行约 1 格/秒。原先在 x 约 3.50、4.85、6.65 发出三次混凝土步行声。试验场借用原版低姿势，原来的步声采样没有读到独立卧姿。转运仓此前直接排除了卧姿。现在两边共用 [MotionDriver.Frame.contact](../modules/src/motion/java/io/github/nanamimanatsu/mceft/motion/MotionDriver.java) 读取服务端身体和实际位置。普通地图试走仍可在没有动作驱动时根据角色姿态采样。
- 冲刺后按 C 滑步，前进输入为零。原 SIDE 出现 3 次蹲走事件，速度依次为 7.2、4.5、1.8 格/秒。侧向动作接管期间停止累计普通步距，侧滚也不冒充爬行。没有给滑步套上翻越或卧倒的声音。
- 平地松开冲刺，第一刻可能仍快于 3.5 格/秒。原逻辑把 7.2 → 5.3 → 3.4 → 1.5 → 0 格/秒的减速当作走路。现在[步态检测](../modules/src/main/java/io/github/nanamimanatsu/mceft/audio/step/StepCadence.java)结合移动输入和连续减速保留急停候选，重按方向键、离地或换姿时撤销。没有输入信息的地图路线按连续减速估计。沿用 500 毫秒窗口、140 毫秒停稳和 135 毫秒接触间隔。普通大厅出口有半格落差，最后几步处于腾空，不能用它验证平地急停。
- 以每 1 格实际水平爬行触发一次作为试验值。进入和退出卧姿时重置距离，停下、转身和游泳不补发步声。原始材料未给出足以定标的动画触地时刻。技能、负重和地表的最终节奏另验。

## 本地录音

维护者提供的脚步事件清单中，ProneSoundBank 与 ProneDropSoundBank 分开。按组名、片段名和基础音量交叉核对，[映射](../modules/src/main/java/io/github/nanamimanatsu/mceft/audio/MovementRecordings.java)中的爬行部分选定 114 条移动录音，未引入合成声音。混凝土、土壤使用 0.7，沥青、砾石用 0.8，雪用 0.6，其余用 1.0。薄木与木地板复用原片段。沼泽引用与土壤相同的原片段，保留各自的基础音量。薄金属只取有明确组名的一组。原始组名和片段仍不能证明每个游戏表面的最终绑定或距离曲线。

本页保留爬行接入时的文件数与协议版本。后续[起跳映射](../docs/research/19-steps-and-recordings.md)补充 76 段，当时使用 `mceft:step_v3`，转运仓位置与声音载荷分别为 10 和 11。新一轮[地表与动作复核](../docs/research/19-steps-and-recordings.md#动作与地表复核)使用 `mceft:step_v4`，转运仓声音载荷为 12。

开发库和私用包优先读 `active`。只有 `index.tsv` 中列出的指定原名、`reserve/<sha256>.wav` 和文件内容一致时，才按键补充爬行录音。单独的配置覆盖目录独立加载。原有 498 个启用文件加 114 条共 612 个，脚步 124/140 组，缺原有 14 组及厚木、金属垃圾两种爬行。缺失时保留事件、状态提示和静音，不借用普通步行声。历史测试包保持不变。

`mceft:step_v2` 只供双方都支持新步态的地图试走连接使用。未协商此通道时不接管原版脚步。转运仓试验的 contact 载荷版本为 8，其余载荷不变。测试客户端与服务端需配套重建并重启，资源重载只能更新采样。普通包不附录音。

## 串行复跑

按[单人试验](solo-movement.md)准备个人按键 P。Windows、JDK 21.0.1、Gradle 8.14、MC 1.21.1、NeoForge 21.1.265。以下命令使用本地提供的 PCM16 WAV。每轮只需一个客户端。

```powershell
$case = [guid]::NewGuid().ToString('N')
.\modules\gradlew.bat -p modules --offline check jar verifyModJar privateJar
.\modules\gradlew.bat -p modules --offline runMotionClient "-PmotionCase=$case" -PmotionCheck=true
$trial = "modules/build/motion-trials/case-$case"
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
& $java -Xmx900m -cp modules/build/classes/java/main tests/audio/ReplaySteps.java dev-assets/audio/active $trial
& $java -Xmx900m -cp modules/build/classes/java/main tests/audio/ReplaySteps.java modules/build/private/mceft-0.1.0-SNAPSHOT-private.jar $trial
```

[离线回放](audio/ReplaySteps.java)从每条路线首个接触前 100 毫秒开始，按实际事件时刻、序号和地表选择采样。用生产 StepMixer 在 48 kHz 单声道混音，关闭环境层，玩家与地表增益为 1。逐帧和独立叠加结果比较，容差为一个 PCM16 单位。漏序、间隔过短、缺失或全静音、削波、混音不一致均报错。输出位于 `modules/build/reports/audio-preview/steps/case-<编号>/`，同名文件会被覆盖。

## 本次结果

完整回归 15 条路线、16 次恢复。108 次本人接触均按序到达预览入口。离线从开发目录和新私用包各回放一次，15 份 WAV 逐份 SHA-256 相同。包含 70 步行、7 冲刺、19 蹲行、6 落地、1 急停、5 爬行。下表为这次录音中的事件位置，单位秒，后续运行可能略有差异。

| 录音 | 核对位置与预期 |
| --- | --- |
| CRAWL.wav | 2.95 至 7.75 五次爬行，中间停顿。8.90 和 9.35 蹲走，10.25 起站立走 |
| SIDE.wav | 0.10 冲刺，滑步期间无普通落脚，1.70 恢复蹲走 |
| WEST.wav | 0.10 石面冲刺，0.35 和 0.55 木面冲刺，0.90 一次木地板急停，1.80 恢复步行 |
| EMPTY.wav | 0.10 石面，0.50 木面，2.70 至 5.05 低顶蹲行，8.95 冲刺 |

自动试验的主音量为零。输出文件只复现已接收的本人事件，未录制耳机、天气混音、网络抖动或其他人的真实体验。维护者原始听感问题是否完全相同仍需手测。

一台[隔离专用服](raid-field-motion.md)用内存连接在 462 刻完成两处场地回归。同场两人收到自己 8、9 次，收到同伴 9、8 次。东侧对照收到自己 1 次、其他人 0 次。只核对消息分发和接收，未用第二个游戏客户端代替实听。

按[编辑器与重载验收](pack-editors.md)用魔暗正式包 1.0.0 副本串行运行两个 1280×720 单客户端对照。带库组首次加载、翻译重载及入场后重载均为 612 个文件、124/140 组、14 层。空库组沿用前一次生成的试验地图，三次均为 0 个文件、0/140 组、0 层。两组均通过出口、主世界还原及原始模组文件指纹核对。
