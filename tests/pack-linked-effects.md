# M3 C34 · 整合包客户端的身份与飞行许可

2026-12-29 · [#227](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/227) · [服务端交接 C33](pack-field-effects.md) · [玩法提示 C20](pack-host-ui.md)

## 这次验证什么

只开一个整合包客户端，经本机回环连接开发专服。临时角色在主世界已变身，可以飞行，但始终没有起飞。用个人方案 P 跑转运仓，途中开包、跳跃、过门、撤离。核对能力在两端的交接，确认战局行程没有写入主世界的访问记录。

- [服务端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostEffects.java)用已安装模组的公开接口准备一次临时身份和过去维度回程点。入场前和返回后查询主世界周围 1 格、最近 40 刻，离场前查询西场出口周围 32 格、最近 6000 刻，覆盖本次路线。检查变身、审判身份和回程点。没有给客户端手工设置飞行许可。
- [客户端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldMagicHudMixin.java)从主项目模组已解码的身份更新中确认是预期角色且已变身。只保留比对结果，收到清除通知时复位。入场前和返回后检查身份和许可。[场内](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostUiExercise.java)每次控制更新检查飞行许可及实际飞行标志，记录位置范围并统计真正显示背包的次数。这些计数不能换算成服务器刻数或帧率。

## 如何复跑

按[整合包准备](pack-navigation.md)生成同一副本的 1280×720 无 MCEFT 基线。完整组另需[本地录音](../modules/README.md#本地音效和私用构建)。两组使用新代号，顺序运行。以下命令从仓库根目录执行。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE full34 --baseline small16 --navigation depot --editors --recordings --jump --host-effects
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE plain34 --baseline small16 --navigation depot --editors --jump --without-host-ui
py -B -X utf8 -m unittest discover -s tests -p '*_test.py'
```

[运行器](../tools/check_field_pack.py)将本项限定为单客户端常规撤离，不能同时启用双客户端、维护收局或去除主项目玩法模组。检查 `modules/build/pack-trials/case-<代号>/` 中的 `server.log`、`client/host-effects.tsv` 和 `client/host-ui.tsv`。离线[反例](host_effects_test.py)包括缺少正对照、采样顺序错乱、未开包、未跨过场地、飞行状态矛盾和残留访问记录。

## 复核结果

Windows、JDK 21.0.1、Gradle 8.14、Minecraft 1.21.1、NeoForge 21.1.265。完整组加载 19 个客户端模组和两个试验包，服务端 12 个模组。正常撤离耗时 22.95 秒，结算为匆匆逃离（`RUN_THROUGH`）。

| 观测项 | 入场前 | 西场 | 返回后 |
| --- | --- | --- | --- |
| 服务端飞行许可和客户端飞行许可 | 均开启 | 均关闭 | 均开启 |
| 服务端附近访问记录 | 1 | 0 | 1 |
| 客户端魔法身份文字绘制帧数 | 307 | 0 | 48 |

西场共检查 642 次，其中 196 次显示背包。X 从 1.12 延伸到 13.735 格。两种主项目面板各被拦截 3 次。录音静音加载并重载，8 次本人接触均找到素材，听感待人工检查。对照组仅从两端副本去除 majomagic、curtaincall 和 majotrial，提示记录为 `ABSENT`，22.80 秒撤离。

退出两组后重新读取主档和备份。原生物品、经验、分数、生命和饥饿值相符，胸甲在存档槽 102。完整组仍有变身标签、主世界回程点 (-0.5, 80, 0.5) 和飞行许可。两库完整性与外键检查通过，均有一次匆匆逃离、一次迷失、一个回收场次、零个在局角色，72% 电池仍在原背包内。

仅重建和重启隔离试验两端，不改原实例或发行包。未测试真人键鼠、主动飞行过渡、活动审判、全部法术、跨网连接和正式服。YSM 原生库错误 54 与外部版本检查告警仍在，未确认 YSM 模型同步。
