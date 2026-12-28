# M3 C21 · 编辑器按键和资源重载

2026-12-27 · [#163](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/163) · [#164](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/164) · [整合包清单](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/52)

## 复现和修复

在魔暗正式包 1.0.0 的隔离场地打开背包，中键按下并松开，滚轮输入 −0.5、−0.5、+1 格。普通快捷栏、已注册按键和背包页面看起来都正常。实际读到蓝图库的键盘、鼠标按键、滚轮累计回调从 6 / 0 / 2 增至 6 / 2 / 5。未观察到蓝图写入。

[场地输入](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/FieldInput.java)需把开包后的鼠标交给屏幕，蓝图库在这条路径上也能收到鼠标。[可选适配](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/EditorFeedMixin.java)在两个试验维度让蓝图库跳过按键、鼠标按键和滚轮处理，事件仍能到达游戏界面。只在加载 MaFgLib 的试验客户端挂接。离场后沿用主项目配置。

## 实际注册的快捷键

按副本运行时的当前值和默认值记录。来源包括 Minecraft 的 102 项映射，以及蓝图库另行登记的 82 项，其中 32 项有绑定。后者在副本内的当前键位均与默认一致。这里没有导入日常实例的用户键位。

| 入口 | 有关绑定 | 验证位置 |
| --- | --- | --- |
| CAD Editor 0.1.0 | I、J、N、R | 主世界 R 打开 CAD 界面。入场和背包内核对按下、重复和释放 |
| Axiom 6.1.5 | 0、左 Alt、右 Shift、R | 读取非空映射，核对主世界恢复、场内按键状态和队列，不授予编辑权限 |
| Forgematica 0.4.3，登记名 Litematica | 79 项。主菜单 M、设置 M+C、渲染开关 M+R。位移和模式相关修饰键包含左 Alt 和左 Ctrl | 核对独立输入处理、组合键、滚轮、页签点击与重载前后的配置 |
| MaFgLib 0.4.3，登记名 MaLiLib | 3 项。设置 A+C | 复核按键、判定环境、组合顺序、消费规则和重载后的配置 |

[专项回放](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/EditorExercise.java)在进出场两次通过主世界按键、滚轮和物品栏中键确认三条处理路径均有响应。场内无菜单时测一轮，开包后在开门前、资源重载后和过门后三轮核对。开包后另测 A+C、M+C、左 Alt 或左 Ctrl 加滚轮。只有局内专用处理可用，外部按键队列、快捷栏和屏幕应保持原样。通过游戏的鼠标移动、左键按下和释放回调点击地图页签，并还原游戏光标记录。不操作系统鼠标。

## 复跑

按 [C16](pack-navigation.md) 留好无 MCEFT 的两种基线和一份全新地图记录。逐条使用新的本地代号。带 `--recordings` 时需事先准备[本地录音库](../modules/README.md#本地音效和私用构建)。该选项只让临时客户端只读加载原有样本。版本目录、系统音量与个人键位文件不改动。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE silent21 --baseline small16 --navigation depot --editors --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE sound21 --baseline small16 --navigation depot --editors --recordings --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE large21 --baseline large16 --size 1920x1080 --navigation depot --editors --recordings --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE wrong21 --baseline large16 --size 1920x1080 --navigation wrong --editors --recordings --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE original21 --baseline small16 --without-maps
```

Windows、JDK 21、Minecraft 1.21.1、NeoForge 21.1.265。每轮一个发行客户端和本机回环开发服，个人方案。重建试验包并重启两端，以本次版本重新生成回放。临时目录中的 `blueprint.tsv`、`editors.tsv`、`paperReload.png` 和进出场日志只供本机复核。

## 结果与限制

- 1280×720 和 1920×1080 的正确图、1080p 的区域不符提示均通过。各自回放内，开门前、重载后和穿门后的不透明内容区逐像素一致。重载后保留原页面和资源包选择。地图权限、按键、物品归属和旧航点按 [C19](pack-paper.md) 复核。
- 各轮进场前、返回后的蓝图库调用均为 6 次键盘、2 次鼠标按键、2 次滚轮。局内专项操作没有新增蓝图库原处理，页签仍然响应。首轮修复后测试覆盖 M+R、M+C 和中键滚轮，随后两种尺寸又加测 A+C、左 Alt 与左 Ctrl 加滚轮。无 Xaero、未启用专项的单人旧流程通过。
- 客户端初次加载和入场重载都检查本地录音。此轮带库为 498 个文件、106/120 组脚步、14 层环境，有喘息。空库对照为 0 个文件、0/120 组、0 层。后续[爬行回归](crawl-audio.md)将脚步总数扩充到 140，带库预期改为 612 个文件、124 组脚步，空库仍为 0。测试副本主音量为 0。这里的证据限于资源读取、解码与界面渲染，实际听感单独核对。
- 一次错图回放在进场前关闭主世界地图后中止。原报错没有区分屏幕、光标和按键，不能倒推当时哪一项发生变化。单人回放现等待窗口在前台才发送场外操作，分别检查未关闭界面、光标抓取和绑定变化。没有强抢桌面焦点或放宽抓取检查。复跑时四次光标检查均在前台且已抓取。
- 临时改动快捷键值、独立绑定、场景计数、重载标记、声音记录和 PNG 尺寸等 16 种反例，核对程序均拒绝。524 项自动检查通过，普通 JAR 不含本轮输入适配和回放。

未覆盖合法编辑权限下的实际建造、蓝图投影、物理键鼠跨窗口长按、线上联机服和完整听感。没有向主世界添加任何绑定，未改录音和声音参数，未部署。
