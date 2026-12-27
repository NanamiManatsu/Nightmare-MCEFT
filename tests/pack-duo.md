# M3 C14 · 两人交替整备

2026-12-27 · [#148](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/148) · [整合包兼容性](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/52)

## 条件与复跑

沿用[整合包副本](pack-check.md)的 Windows、Java 21、MC 1.21.1、NeoForge 21.1.265、魔暗正式包 1.0.0 和离线依赖。先跑单人基线。确认结束后才启动双人同服。两次代号各使用一次。测试工具只读取本地发行依赖、模组、选定配置及资源包，使用新世界、新建的客户端目录、临时白名单与本机回环随机端口。

```powershell
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE clean14 --size 1280x720
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE duo14 --size 1280x720 --baseline clean14 --duo
```

[运行器](../tools/check_pack.py)只在显式选择 `--duo` 时启动两个发行客户端。两人的日志、显示与输入快照、资源目录和选项分别保存。两个账号均无管理权限。退出或失败均只回收本次启动的进程。临时存档留在本地构建目录。

## 交错顺序

1. [服务端观察工具](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/DuoGuard.java)留给甲第四格 3 个黏土球，乙第四格 7 根木棍。记录每个原版物品槽，每个服务端刻比较全部物品。两人各有一份版本 6 的整备档，六种样品相同，实例 ID 两两不同。
2. 甲从仓库抓住背包，按 R 旋转，在目标格悬停。[客户端观察工具](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/DuoClient.java)逐次核对原包 ID、合法预览、选中栏、鼠标与尚未提交的版本。乙在主世界，确认没有整备请求、显示状态或私仓内容，至少看见 3 帧原版快捷栏绘制后再测试 1、T、Esc、R、E、4。
3. 乙关闭原版背包并恢复第四格与光标。收到确认后甲才松手，将背包移到 (4,6)，退出整备再测按键。交换角色，乙在自己的仓库拖动，甲在主世界执行相同步骤。两个方向都需在对方放手前完成。
4. 两端对照无 MCEFT 基线的 102 个键位、资源包选择及 R 的按下、释放和下一状态。主世界中 Axiom、CAD Editor、majomagic 各按原行为处理，CAD 界面可打开。整备者按 R 不改变这三个外部队列。
5. 关服后用[独立进程](../modules/src/packFixture/java/io/github/nanamimanatsu/packfixture/PackFixture.java)分别重读两份私仓和两个原版玩家存档。核对每人所拿背包正是本人的原始 ID，版本各从 6 到 7，只有该包坐标和方向改变。原版背包只保留各自的标记物品。

## 结果

| 本机开发服 | 同时在线 | 输入和库存 |
| --- | --- | --- |
| 初跑 | 485 个服务端刻 | 双向按键、拖动期间原版库存逐刻比较和两个私仓回读通过 |
| 重新建档复跑 | 494 个服务端刻 | 收到对方悬停信号后，双方各观察满 3 帧快捷栏。两份私仓仍各只提交一次。新增原版玩家存档检查通过 |

复跑先重建单客户端基线，加载 72 个客户端模组和 15 个服务端模组。加入普通构建 `69ea28e3bf66d45673c42b0864b3a03773edb4c8851d607e8fd4354902e008f1` 后，双方客户端各 73 个，服务端 16 个。均包含独立测试工具。自动化 517 项通过，普通 JAR 无测试工具。开发服仍有[既有 YSM 原生库加载问题](pack-check.md)，未把模型同步计为通过。

此项确认在主世界打开整备期间的输入和物品隔离。局内地图、雷达、姓名以及跨维度恢复需在动作场地另外测试。[同局争用与换手](raid-field-peers.md)和[实际断线重接](raid-field-rejoin.md)已有精简环境记录，未在本次整合包试验中重做。未测物理键鼠、远端服或正式部署。
