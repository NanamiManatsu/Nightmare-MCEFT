# 工程模块

在本目录打开 Gradle 工程。当前只有一个模组 `mceft`，入口位于 [Mceft.java](src/main/java/io/github/nanamimanatsu/mceft/Mceft.java)。加载时输出 `MCEFT initialized`，仅在主动进入后写独立档案，保留原版背包和标题画面。玩法范围见[子项目边界](../docs/decisions/002-subproject.md)。

## 构建

使用 JDK 21，将当前终端的 `JAVA_HOME` 或 IDE 的 Gradle JVM 指向该 JDK。项目使用 Gradle 8.14、NeoGradle UserDev 7.1.39 和 [Minecraft 1.21.1](../docs/decisions/001-minecraft-neoforge.md) 对应的 NeoForge 21.1.265。构建版本由 [gradle.properties](gradle.properties) 中的 `neoForgeVersion` 指定，打包时同步生成运行时版本范围 `[21.1.265,21.2)`。首次构建需要联网下载 Gradle、游戏文件和依赖。

从仓库根目录在 PowerShell 执行以下命令。Linux 和 macOS 使用 `./gradlew`。

```powershell
Set-Location modules
.\gradlew.bat --version
.\gradlew.bat build
```

查看 `build/libs/mceft-0.1.0-SNAPSHOT.jar`。构建时 `verifyModJar` 检查入口类、模组描述文件、ID 和版本。Gradle 的 `test` 任务执行 JUnit 5 库存模型测试。

## M3 A1 无客户端建局

在 `modules/` 下执行 `.\gradlew.bat admissionTest --rerun`。此任务用临时档案和本机 SQLite 验证两人共同建局、中断恢复与原回执，已接入 `check`。初次运行需下载 JDBC 驱动。代码在 [admission](src/admission/)，用例在 [admissionTest](src/admissionTest/)，均独立于运行模组。现有存档和客户端无须更换。详见[验证记录与故障复跑](../tests/raid-admission.md)。

## M3 A2 同图双场地

在 [A2 验收记录](../tests/raid-fields.md)查看复跑命令和实测边界。单台本机专用服依次执行 `prepare`、`recover`、`audit`，每阶段自动停服。独立目录为 `build/field-trials/case-<编号>/`。[runFieldServer](field-probe.gradle) 和 [联机试验](peer-trial.gradle) 按各自入口加载两个维度、[服务器夹具](src/fieldProbe/)、[消息编解码检查](src/fieldWire/)和 SQLite 驱动。普通 `runServer`、客户端及发布 JAR 保留原入口和存档。

## M3 C1 同局搜包

[同局搜包和争用](../tests/raid-loot.md)沿用 `admissionTest`，在单独的 v3 库核对两份整备档的个人发现、共享物品和重启恢复。无需启动客户端。

## M3 C2 个人结算

在独立 v4 库复跑[满仓撤离与连续两局](../tests/raid-campaign.md)，覆盖 PMC 结果、跨场持有、重连和故障恢复。由场地采样自动结算。

## M3 C3 玩家 SCAV

[原局搜包和撤离移交](../tests/raid-scav.md)在 v5 试验库核对同账号第二身份、装备归属、移交和强制整理。

## M3 C4 回保和领取

[关局回保和任务埋藏](../tests/raid-insurance.md)使用独立 v6 库验证逐件投保、实际去向、到期和临时仓恢复。

## M3 C5 计划维护

[维护通知和幸存结算](../tests/raid-maintenance.md)在 v7 库分开验证计划维护、普通到期、主动放弃与意外中断。

[双场地连续两局](../tests/raid-depot-campaign.md)通过同一个 `runFieldServer` 入口分别复跑两次原包换手和死亡后 SCAV 捡回。按路线使用新目录，两个分支不能混跑。

[主项目人物隔离](../tests/raid-player-boundary.md)使用独立的 `isolate`、`swapRoles`、`home` 三阶段，通过服务器原版存盘和 MCEFT 试验账本分别验证交接。

[双人动作与交接](../tests/raid-field-motion.md)用独立的 `motion` 阶段复跑同场动作、碰撞、搜索、听者隔离和实际撤离计时。

[双客户端联机](../tests/raid-field-peers.md)使用 `runPeerServer` 与两个独立的 `runPeerClient`，验证同一只背包连续两局的归属和异场可见性。用 [rejoin](../tests/raid-field-rejoin.md) 复测实际断线、离线撤离和主项目按键。只检查报文时执行 `peerTest`。

[整合包试验](../tests/pack-check.md)用独立观察工具对比发行客户端和本机开发专服，按文档从仓库根目录调用。`packProbe` 与 `packFixture` 均不进入普通 JAR。另见[满仓和装备位拖出](../tests/pack-equipment.md)。[单人场地副本](../tests/pack-field-controls.md)仅用本地临时 JAR 复测个人按键和退出。

## M3 B 单人动作路线

在 `modules/` 下执行 `.\gradlew.bat motionTest --rerun` 只跑规则测试。执行 `.\gradlew.bat runMotionClient` 进入单人路线，加 `-PmotionCheck=true` 使用[本机个人方案](../tests/motion-input.md)自动跑十二轮，含[中键观察和卧姿通道](../tests/look-prone.md)、[越障路线](../tests/traversal.md)与[侧向和滑步](../tests/lateral.md)。每次只开一个客户端，使用新的开发世界。详见[按键、回放与结果](../tests/solo-movement.md)。

[人物规则](src/motion/)、[试验场](src/depot/)与[测试](src/motionTest/)由[独立任务](motion-trial.gradle)管理。正常客户端、服务端和两个 JAR 都不加载试验场，无须更新玩家文件。

## 复跑库存样例

从 `modules/` 执行以下命令。每次执行都从[内置模板](src/main/resources/mceft/items.json)重建内存快照，无需客户端或世界存档。第二条命令单独复跑背包换手样例。

```powershell
.\gradlew.bat test --rerun
.\gradlew.bat test --tests "*InventoryTest.handoff" --rerun
```

报告位于 `build/reports/tests/test/index.html`。样例覆盖甲仓库、甲随身、地面、乙随身、乙仓库五个位置。M1.3 通过 Inventory 实际执行换手。并发争抢、版本冲突和失败回滚可用 `--tests "*InventoryTest"` 复跑。模型约束见[决策 003](../docs/decisions/003-domain.md)。

## M1.5 双人恢复测试

在本目录运行 `.\gradlew.bat test --tests "*RecoveryTest" --rerun`。测试只终止自己启动的临时 JVM。参见[六项场景与结果](../tests/)。

## M1.4 原型存储

在本目录运行 `.\gradlew.bat test --tests "*RaidStoreTest" --rerun`，用临时目录验证重新打开、拒绝覆盖、写入中断、重复结算和仓库容量不足。见[存储决策](../docs/decisions/004-checkpoint.md)。

## M1.2 服务端模板目录

服务端启动时加载[物品配置](../content/README.md)，停服时清空引用。通过 `Mceft.catalog()` 读取可选目录。启动前、停服后或加载失败时目录为空，调用方应停止处理物品请求。

[ItemCatalog](src/main/java/io/github/nanamimanatsu/mceft/catalog/ItemCatalog.java) 提供 `latest(key)` 与 `find(key, revision)`，缺失时返回空 Optional。`create(key, quantity, chargePercent)` 使用最新修订、随机 UUID 和初始版本 0 创建实例。数量必须显式提供，电量用 OptionalInt 表示。未知键或非法数量会抛出 IllegalArgumentException。新实例尚无位置，由 Inventory.add 同时提交实例与放置记录。

执行 `./gradlew test --tests "*ItemCatalogTest" --rerun` 可单独验证配置读取与实例创建。目录加载不依赖玩家登录。

## M2 整备仓库

客户端和服务端使用同一构建，执行 `/mceft stash` 打开仓库。调试时先执行 `/mceft enter`，管理员在全新空仓库执行 `/mceft sample`，用 `/mceft list` 查询 ID，再用 `/mceft use <水壶ID> 15` 测试部分消耗。右键仓库里的背包、分袋胸挂或便携安全箱，在浮动菜单点击装备。右键中栏已装备的图标，点击解除装备。详见[协议和存档边界](../docs/architecture/m2-stash.md)及[测试命令](../tests/README.md)。执行 `.\gradlew.bat test --tests "*StashTest" --rerun` 可单跑仓库与协议用例。

### M2.5 拖放

双击容器、右键选择打开或从详情打开空间。拖标题栏移动浮窗，点击窗口置顶，重复打开同一容器会回到已有窗口。可在多个浮窗、仓库和已装备容器的网格间拖放。禁止把容器放入自身或其子孙容器。Esc 逐层关闭。

图标跟随指针，落点底色对齐格子。黄色表示当前朝向能放入该容器，松手时按主袋优先、其余分区按名称排序、每区逐行找空位。直接拖到具体格子可以指定位置。

按住左键拖动物品，移动达到 5 个界面逻辑单位开始拖动。可在仓库与中栏已装备容器的网格间移动，按 R 切换允许旋转的物品朝向。原格绿色表示允许放置，红色表示不可放置。仓库中的容器可直接拖至亮绿的对应空装备槽。松手提交，Esc 或右键取消。普通右键弹出菜单，查看进入详情，打开进入容器空间。Alt 加左键可直接装备或卸下，容器内的装备需先移回仓库。

### 拆分与使用

按住 Ctrl 左击，松开时快捷转移整件物品。仓库侧依次找已装备的背包、胸挂和安全箱。每个容器内先尝试整堆合并，再找空位，必要时旋转。装备侧物品回仓库，直接点击已装备容器图标则连同内容卸下。浮窗内按最外层容器归属判断方向。无装备容器或空间不足时不移动。Alt 左击仍用于穿脱装备。

按住 Ctrl 左拖一堆物品到空格，松开鼠标选择拆出的数量，默认一半向下取整，原堆至少留一个。普通拖到同类堆上会整体合并，超过堆叠上限时不移动。右键水壶选“使用”，或在检视窗点击“使用”，默认选中全部剩余资源。用完保留空壶。当前只扣资源，不恢复角色水分。

拖动滑块、输入数字或按方向键调整。点击数字可全选。按 Enter 或点“接受”提交，按 Esc、右键或点关闭取消。

### 整备字体

整备界面上下导航使用原创点阵图标。1280×720 下常规文字至少 11 像素，单格物品在高度足够时也显示短名。资源包重载后自动重建图标与文字缓存，详见[显示与重载](../docs/decisions/005-stash-ui.md)。

整备界面从客户端系统读取字体。西文优先 Bahnschrift，中文优先思源黑体、Noto Sans CJK SC、微软雅黑等。没有合适字形时整条标签回退到游戏字体。字体不随模组分发，系统字体不同会影响字形和宽度。原版界面不受影响。更换字体后重启客户端。

## 本地音效和私用构建

**下载测试包**　[含音效的完整 JAR](../artifacts/mceft-0.1.0-SNAPSHOT-private.jar) 沿用构建时的 `private` 文件名，包含启用和备用录音。仓库用 Git LFS 跟踪这份获授权的成品。使用 Git 克隆后，若文件只有几行文本，请安装 Git LFS，在仓库根目录运行以下命令。

```powershell
git lfs pull --include="artifacts/mceft-0.1.0-SNAPSHOT-private.jar"
Get-FileHash -Algorithm SHA256 -LiteralPath .\artifacts\mceft-0.1.0-SNAPSHOT-private.jar
```

本次测试包来自[源码提交 566ce8f](https://github.com/NanamiManatsu/Nightmare-MCEFT/commit/566ce8f6b49f40c766e01f030b36ca2adab12fd4)，大小为 413,406,483 字节，SHA-256 为 `1a45a4c085ff903be928252fda422ed943e51f171b86eb92f36b0c1bd20397a2`。

**本地构建**　在仓库根目录的 `dev-assets/audio/active/` 放入已准备好的采样。该目录存在时，正常执行 `gradlew build` 会额外生成 `build/private/mceft-0.1.0-SNAPSHOT-private.jar`。常规包 `build/libs/` 始终不含音效。两个文件的模组 ID 相同，客户端只装一个。开发服可以使用同版常规包，服务器只同步事件。构建不会覆盖 `artifacts/` 中的测试包。素材源目录和独立映射表继续留在本机。

- `active/` 下的 WAV、OGG 和 `sounds.tsv` 进入私用包。可选的 `reserve/` 和 `index.tsv` 也随包保存。开发目录与内置包会对照[爬行映射](../tests/crawl-audio.md)和[地表与动作映射](../docs/research/19-steps-and-recordings.md#动作与地表复核)，从索引指向的录音中按名称和校验值补充缺失组。完整测试库启用 1,179 个文件，含动作 351/351 组和环境 14 组，包含[翻越与攀爬](../docs/research/19-steps-and-recordings.md#翻越与攀爬)。接触事件使用 `step_v5`，转运仓声音载荷版本为 13，客户端与服务端应同步更新并重启。其余备用录音不解码。不要把完整音效库放入 active。
- `runClient` 优先加载开发目录。安装后的客户端可用实例内的 `config/mceft/audio/` 整套替换内置采样。删除该覆盖目录后恢复内置库。按 F3+T 重新加载后，用 `/mceft map listen` 恢复地图输出。换包需重启。
- 例如将多条录音放到 `steps/wood/walk/`，或只放一个 `steps/wood/walk.wav`。也可以在库根目录用 UTF-8 的 `sounds.tsv` 逐行填写键名、相对路径、可选录音增益，用制表符分隔。路径用正斜杠，同键多行提供变体。同文件被多个键引用时增益需一致，默认 1，范围 0 至 32，放大时按整段峰值限制。缺失音层静音，异常文件见日志。
- 支持 PCM16 WAV 和 Ogg Vorbis，单声道或双声道，8 至 96 kHz。启动和资源重载时异步解码为 48 kHz 单声道，单文件上限 24 MiB 和 96 秒，普通目录最多 1,024 个启用文件，输入 256 MiB、解码结果 256 MiB。带索引的备用库允许额外启用 200 个文件并增加 32 MiB 解码空间，总输入上限不变。键名见[接触面与录音](../docs/research/19-steps-and-recordings.md)。

## 战局声音试听

进入支持 MCEFT 的开发服，执行 `/mceft enter`，收到会话确认后选择一条命令。再次试听会替换上一段。

**环境对照**　先听 `weather`，再听 `outdoor`。两段各 16 秒，使用同一场从傍晚持续到入夜的风雨。第 4 秒至第 12 秒，前者在木屋内，后者留在室外。第 13 秒起，两段声音重新一致。详见[场次时钟与环境声](../docs/research/16-environment-audio.md)。

**装备对照**　四段各 8 秒。以 `switch` 为例，0.25 秒起每半秒播放一次石地脚步，2 秒戴上独立耳机，4 秒切到头部附属耳机，6 秒摘下耳机。第 4 至第 7 秒叠加低体力喘息。

| 命令 | 效果 |
| --- | --- |
| `/mceft audio status` | 查看载入的文件数、地表动作覆盖数、天气层、喘息及警告数 |
| `/mceft audio weather` | 随风雨变化进出木屋 |
| `/mceft audio outdoor` | 相同时刻与天气，全程室外 |
| `/mceft audio normal` | 普通听感基准 |
| `/mceft audio clear` | 偏清晰的测试预设 |
| `/mceft audio warm` | 偏温暖的测试预设 |
| `/mceft audio switch` | 在同一条路线上演示穿戴、切换与卸下 |
| `/mceft audio stop` | 立即请求停止并释放本次输出 |

客户端在试听或进入有音效的试走地图后创建独立音频线程。预渲染完成后用独立 OpenAL 上下文播放。环境对照使用主音量乘以天气音量，装备对照使用主音量乘以玩家音量。两组都跟随游戏暂停。切换游戏所选输出设备、资源重载、离开会话或断线时终止当前试听。设备不可用时提示错误，保留原版和其他模组的播放。

主音量或对应音量分组为零时，聊天栏会提示哪项已静音。试听不会改动音量。以上六段使用本机固定输入，不读取实际穿戴、移动或健康值。按[验证说明](../tests/README.md)可脱离游戏导出六份对照 WAV。

## 服务端场次测试

客户端和开发服使用同一构建。先执行 `/mceft enter`，再执行 `/mceft environment join`。等聊天栏显示场次编号、已过时间、剩余时间、局内时刻与天气强度。加入本身不会播放声音。

| 命令 | 结果 |
| --- | --- |
| `/mceft environment status` | 查看最近一次校时推算的当前状态 |
| `/mceft environment weather` | 从当前场次时刻试听，沿用第 4 秒进屋、第 12 秒出屋的测试路线 |
| `/mceft environment outdoor` | 从当前场次时刻试听，全程在室外 |
| `/mceft audio stop` | 只停止声音，保留天气同步 |
| `/mceft environment leave` | 停止场次试听和同步，保留整备会话及单独启动的本机试听 |
| `/mceft leave` | 关闭整备会话并停止全部试听和同步 |

同一开发服共享一个 30 分钟的测试场次。首分钟从晴天转雨，约第 35 秒雨势最强，第 55 秒转晴。中途离开后重新加入，天气从该局当前进度继续。断线重连需要重新执行进入和加入命令。场次到期后再次加入会创建新场次。

两条场次试听命令使用服务端提供的同一份预报，从发起时刻预渲染最多 16 秒，到期截短。先后执行会取到不同时刻，逐采样对照请用上方固定输入。两组共用独立单声道输出。客户端不上传音频，不改变原版世界时间、天气或库存。正式匹配、跨重启恢复、HRTF 和语音聊天尚未接入。

## 步行路线与测试撤离

**已有地图**　管理员用 `/mceftmap` 标注现有地形。玩家用 `/mceft enter` 进入整备会话，确认后执行 `/mceft map join <地图名>`。每场首次加载该名称时固定一份配置。编辑期间可用 `/mceftmap saveas <新名>` 另存后试走。详见[地图编辑说明与完整示例](map-editor.md)。

**内置路线**

在开发服选一块向东至少有 14 格平地的位置。执行 `/mceft enter`，会话确认后执行 `/mceft map join`。加入路线会同时订阅本场环境，开启跟随眼位的风雨声。左上角显示当前区域、目标和撤离进度。无需先加入环境测试。

1. 本场首名测试者的脚下方块是西门中心。向东走 13 格到达东门。途中经过标记为木屋的区域。标注不会生成建筑或移动玩家，已有地形仍会影响通行。可按[相对坐标](../docs/research/17-map-exits.md)准备测试场地。
2. 后加入者沿用相同维度和位置。首次进入任一门区后锁定出生组，只有另一端可撤离。同场退订、断线重入仍保留分组。
3. 在目标门区内连续停留 8 秒。中途离开会取消本次计时，再进入从头开始。成功后退出路线和环境同步，保留整备会话。重复加入只能看到本场已完成的提示。

| 命令 | 用途 |
| --- | --- |
| `/mceft map status` | 查看当前房间和目标位置或剩余撤离时间 |
| `/mceft map step wood [walk]` | 在已加入的路线本地试听指定地表及步态，默认 walk。不会发送给别人 |
| `/mceft map gain wood 80` | 本机木面脚步设为 80%，可调 0 至 100，重启恢复 |
| `/mceft audio stop` | 停止声音，保留路线和撤离进度 |
| `/mceft map listen` | 在当前位置恢复环境声。切换试听、设备或重载资源包后也可使用 |
| `/mceft map leave` | 停止路线和场次同步，取消本次停留计时 |

这是独立的地图测试。服务端按脚底坐标判断门区，客户端按眼位查询房间标注。脚步由服务端识别实际接触面，房间仍需人工标注。不会创建正式参局、发放物品或写入撤离结果。更换维度、死亡或进入旁观状态会中止路线。用 `/mceft environment join` 切回单独的天气测试。

## 本地运行

在 `modules/` 下按需执行，分别使用独立终端。

| 命令 | 用途 |
| --- | --- |
| `.\gradlew.bat runServer` | 启动开发服务端，检查控制台中的模组加载信息 |
| `.\gradlew.bat runClient` | 启动开发客户端，检查模组列表及标题画面 |

开发服使用离线模式。首次执行 `runServer` 时，若没有 `runs/server/server.properties`，会默认绑定本机 `127.0.0.1`。已有配置不会被覆盖，请检查监听地址。看到 `Done` 后可以从本机连接，输入 `stop` 正常退出。开发世界和运行配置保留在本地，不要指向主项目的生产存档。
