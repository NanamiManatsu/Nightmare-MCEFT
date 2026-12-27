# M3 C11 · 魔暗正式包副本接入

2026-12-27 · [#141](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/141) · [兼容清单 #52](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/52) · [第六轮验收](../docs/architecture/raid-verification.md)

## 本轮结论

**在这份副本上，整备期间按一次 R 只旋转一次背包，退出后原来的 R 和 E 均恢复。** 一次只开一个客户端。实际运行发行客户端的 19 个顶层模组和 1 个资源包，配本机开发专服。先不加载 MCEFT，再把同一个普通 JAR 放入两边的模组目录。两轮都有独立观察工具。主世界没有改绑，未授予玩家管理员权限。

| 核对项 | 无 MCEFT | 加载 MCEFT |
| --- | --- | --- |
| 运行时模组，含游戏、加载器及观察工具 | 客户端 72，开发服 15 | 客户端 73，开发服 16，唯一增项为 `mceft` |
| 原版 E | 两次出现原版背包 | 进入前与退出后均为原版背包 |
| 主世界 R | 两次打开 CAD 的界面 | 进入前和退出后的按下、松开和后续队列与基线相同 |
| 整备 | 无入口 | 打开服务端仓库，拖起背包，按 R 后松开，Esc 退出 |
| 物品 | 无测试档 | 版本 6 → 7，原来的 2×3 背包从 (0,0) 移到 (4,6)，顺时针转 90°。其他五件不变，电池仍为 72% |

检查了两次连接、入世、正常离开和服务端停止。库存结果取停服后重读的实例 ID、模板、归属、位置、数量、电量、剩余量和耐久。坐标从 0 开始。在试验进程中用原有样品命令准备独立的六件物品，游戏进程从不授予这一权限。

### R 的实际冲突范围

客户端注册了 102 条按键映射。两次启动及各自退出整备或背包时的结果相同。R 同时分配给 `key.majomagic.magic`、`cadeditor.key.snbt_editor` 和 `axiom.keybind.toggle_replace_mode_cap`。U 同时分配给魔法接受和 Xaero 航点。原版 E、Esc 与 R 分别核对。后续回放还会在 R 前复核热栏和聊天。

在主世界按下 R，三者均收到按下状态，魔法和 Axiom 各有一次排队点击，CAD 打开 Guapi 界面。只据此确认键位分发。是否成功施放技能或修改编辑模式需要对应玩法条件。整备拖动时，在按下前、按下、释放、随后 10 个客户端刻四次读取，三键都未按下且待处理点击为 0。退出后原界面和原队列行为恢复。脚本经游戏键盘处理器派发，拖放经屏幕鼠标事件。未操纵桌面，不覆盖硬件键鼠、焦点切走或按住键跨界面。

[扩展鼠标回放](pack-inventory.md)单独检查 Ctrl、Alt、数量、浮窗、重载和两种尺寸。

## 复跑

使用 Windows x64、Python 3.12、JDK 21.0.1、Gradle 8.14、Minecraft 1.21.1、NeoForge 21.1.265。先配置 `JAVA_HOME`，并将 `MCEFT_PACK_INSTANCE` 指向本机版本目录。该目录上两级应有已准备好的 `libraries` 和 `assets`。需要此项目现有的离线 Gradle 依赖。每次启动使用新代号，仓库根目录执行以下两条命令。

```powershell
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE clean01
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE paired01 --baseline clean01
```

1. [副本工具](../tools/check_pack.py)先核对版本清单、[19 个 JAR 摘要](../docs/architecture/raid-verification.md)和资源包选择。只读取所需文件，游戏目录在 `modules/build/pack-trials` 下。共用本地只读库和资源索引。启动参数由工具生成，不执行清单里的 JVM 参数。使用自动生成的匿名身份，单人白名单，回环临时端口。禁用远程控制、查询和局域网广播。
2. [独立启动任务](../modules/pack-trial.gradle)在本次开发服调用中关掉自动加入主源码的约定。初次调试发现缺少这个开关会把主源码带入基线。客户端用已安装的正式加载器，服务端用开发运行时。配对时普通 JAR 的两份副本均和来源比对 SHA-256。[观察工具](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/PackCheck.java)在两侧断言实际加载状态。
3. [客户端](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/ClientCheck.java)等待入世提示消退，记录模组、键位、资源包和截图。正常断开后，[开发服](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/ServerCheck.java)停止，[独立存档检查](../modules/src/packFixture/java/io/github/nanamimanatsu/packfixture/PackFixture.java)逐项比较六件物品。脚本比对模组增量、按键和资源包。Axiom 异步加入的翻译资源可能晚于首次采样，保留原始记录，比较显式选择列表时剔除该项。
4. 只有两个进程正常结束且验证都通过，脚本才输出 PASS。失败查看生成目录的日志与截图。不要上传日志、第三方文件、角色资料、绝对路径或截图。两侧都要用同一轮构建重启，不能用热重载替换 JAR。未部署到正式服。

## 模组与限制

[运行时清单](pack-mods.tsv)列出 ID、版本和安装侧。每列的 `both` 表示两次都存在，`paired` 表示仅配对时存在，短横线表示这一侧未加载。以下依赖来自本次分发清单和实际运行记录。

- 客户端通过 Connector 2.0.0-beta.17 和 Forgified Fabric API 0.116.15 加载 Axiom 6.1.5。Axiom 的元数据要求 Fabric Loader、Fabric API、Java 17 及以上和 Minecraft 1.21.0 至 1.21.2 之前。实际同时加载 Axiom 客户端 API、Fabric API 子模块及库依赖。Forgematica 与 MaFgLib 同为 0.4.3，Xaero 世界地图与小地图加载了 XaeroLib。
- 服务端从这份分发中选择 12 个顶层模组。乡村乐事与农夫乐事一同安装，魔法、核心、审判、Past Dimension、家具、Hidden Names、CAD、YSM、Architectury 和 Bad Packets 均保留。未安装客户端的地图、蓝图、Axiom 和 Connector。正式服务端清单未提供，不能由这一组推导正式服需要的最小集合。
- 复制 Connector、Hidden Names、CAD 客户端与乐事相关的有限配置。两端配置名单见工具。其余使用新建配置。不复制玩家存档、模型、授权资料、聊天、服务器列表、旧地图或航点。版本目录的设置只读取资源包选择，没有额外导入按键。分辨率 1280×800，界面倍率 2，帧率上限 35，仅限本次自动回放。副本静音，普通构建不带本地录音。
- 两轮的开发服均出现 YSM 原生库加载错误 54。客户端能够看到模型，模型同步仍待验证。还观察到外部版本检查超时。回环连接成功不能证明外部服务可用。后续单列人工操作、地图与姓名、蓝图、双人正式包、真实专服、动态模型、声音和独立 Armory。当前普通 JAR 只覆盖整备等既有功能，未装入 M3 场地和动作试验代码。
