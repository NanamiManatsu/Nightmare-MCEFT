# M3 C20 · 场地内的主项目玩法提示

2026-12-27 · [#161](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/161) · [整合包清单](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/52) · [纸图回放](pack-paper.md)

在 C19 的指南针、过门和开包回放中，转运仓底部还会显示主世界魔法身份，压到生命栏。试验客户端现在在进入场地时暂停两种玩法提示，阻止主世界轮盘和典狱长面板挤走战局操作。回到主世界后恢复原处理。

## 范围

按[整合包基线](pack-check.md)和本地副本实际加载的客户端事件核对。两个[可选适配](../modules/src/fieldProbe/resources/META-INF/neoforge.mods.toml)按各自模组 ID 加载。判定沿用[场地检查](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/FieldNavigation.java)。世界、角色或相机仍在西场或东场时生效，包含取得操作权之前、开包和交接阶段。

| 本地版本 | 观察和处理 |
| --- | --- |
| majomagic 2.0.0 | R 魔法、U 接受。沿用局内输入接管。暂停身份提示的绘制，阻止选名轮盘打开 |
| majotrial 1.0.0 | 当前绑定清单未见额外按键。暂停审判 HUD，阻止典狱长面板打开 |
| majomagic-core 1.0.0 | 实际 ID 为 `curtaincall`。作为副本依赖核对，没有单独挂接 |
| pastdimension 1.0.2 | 其提示已有自身维度判断。保留原处理，未运行专门的过去维度任务 |

[面板名单](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/FieldHud.java)只认两个屏幕类。没有替换全局文字渲染、任意聊天、主项目按键、服务端消息处理或角色数据。模组版本变化后需复核回调、构造参数和实际绘制点。

## 复跑

沿用 [C16 的准备步骤](pack-navigation.md)，准备两种尺寸的无 MCEFT 基线和一份新建的地图记录。下面的代号仅作示例，每次使用新目录。每轮只开一个客户端和本机回环开发服，使用个人方案。重建并重启试验两端，无需修改源实例。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE wrong20 --baseline small16 --navigation wrong --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE right20 --baseline large16 --size 1920x1080 --navigation depot --revisit fresh16
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE plain20 --baseline small16 --navigation bare --without-host-ui
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE old20 --baseline small16 --without-maps
```

[回放](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostUiExercise.java)在主世界两次发送屏幕开启事件，仅核对是否获准，避免替玩家操作面板。在场地中用空列表和空闲阶段数据实际请求打开两个屏幕，断言当前界面和键位队列保持原状。带纸图步骤时，入场、开门前开包和穿门后开包各试一次。在两次背包界面另按 R 和 U。没有向主项目发送指令或模拟审判权限。

`host-ui.tsv` 仅保存种类、三个阶段的回调次数、三个阶段的文字绘制次数和场内面板尝试轮数。移除玩法模组时仅写 `ABSENT`。审判空闲时没有阶段文字，所以核对其渲染回调中止和恢复，未验活动中的审判画面。次数随机器变化，验收只检查阶段、零残留和实际恢复。

## 本地结果

Windows，JDK 21，Minecraft 1.21.1，NeoForge 21.1.265，魔暗正式包 1.0.0 副本，界面倍率 2。

| 回放 | 每种提示的回调次数，入场前 / 拦截 / 返回 | 身份文字绘制次数，入场前 / 局内 / 返回 | 每种面板拦截次数 |
| --- | ---: | ---: | ---: |
| 1280×720，错图、复访 | 371 / 548 / 67 | 352 / 0 / 48 | 3 |
| 1920×1080，正确图、复访 | 354 / 533 / 61 | 337 / 0 / 44 | 3 |
| 1280×720，无三个玩法模组 | 未加载 | 未加载 | 未探测 |
| 1280×720，无 Xaero，原路线 | 329 / 489 / 35 | 311 / 0 / 15 | 1 |

两个尺寸分别用同场景修复前后的原始 `bearing.png` 复核。取画面水平中心左右各 200 像素、距底 30–100 像素的区域。灰字色 `#A8A8A8` 从 318 个像素降至 0，红心色 `#FF1313` 保持 1040 个像素。该比较只针对本次两对画面，其他材质不按色值判定。另对每份完整回放的临时记录改动行序、种类、计数、面板轮数和预期模式，17 种反例均被检查脚本拒绝。

移除玩法模组仅影响两端试验副本。保留 pastdimension、Xaero 和其他依赖，实际绑定只减少 R 魔法和 U 接受。单人回放未改原包和个人按键文件。纸图各组复查了撤离时的物品归属。自动检查 524 项通过，普通 JAR 不含这些试验类和适配文件。

[C34](pack-linked-effects.md)补充了变身角色通过本机连接撤离的检查。仍待维护者使用物理键鼠和真实联机环境核对。暂未覆盖活动中的审判、过去维度往返、服务端玩法消息和权限。YSM 模型同步状态另由整合包清单跟踪。未部署。
