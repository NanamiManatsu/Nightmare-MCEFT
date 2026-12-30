# M3 C7 · 同服玩家的主项目与战局状态

2026-12-27 · [#134](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/134) · [主项目边界](../docs/decisions/002-subproject.md) · [第六项验收](../docs/architecture/raid-verification.md#65同一背包和同一条路线) · [双场地](raid-fields.md) · [连续两局](raid-depot-campaign.md)

使用独立的空白世界和专用服。四份合成整备档分别组成两个队，1 号与 3 号使用原版 `ServerPlayer` 和内存连接，另外两名队员作为各自场内的对照。两个主控角色交替进入 MCEFT，局外玩家可开原版容器并取放物品。

## 三次启动

JDK 21，从仓库根目录执行。依赖齐全可在 Gradle 命令后加 `--offline`。不复用任何实际服务器或玩家文件。

```powershell
Set-Location modules
$trial = [guid]::NewGuid().ToString('N')
foreach ($step in 'isolate','swapRoles','home') {
    .\gradlew.bat runFieldServer "-PfieldCase=$trial" "-PfieldStep=$step" --max-workers=4
    if ($LASTEXITCODE -ne 0) { throw "保留失败现场 $trial $step" }
}
Get-Content "build/field-trials/case-$trial/*.ok"
```

| 阶段 | 可复查的观察 |
| --- | --- |
| isolate | 分别建立两份原版玩家档，计分各 100，MCEFT 试验投保余额各 20。1 号为原包中的电池投保，扣 5，重发只读回一次。错账号、错批次和光标带物品被拒。接管时移除替身，检查玩家与身体只有一份。保持在线 20 个游戏刻，检查局内保存、原版交互和原生伤害隔离。 |
| isolate 断线 | 撤离计时 5/10 秒。主动改变局内生命、饥饿和经验，执行全体存盘。读取实际 `.dat`，其中仍是主项目生命、经验、饥饿、原物品和进入前的效果时长。服务器先发新会话，再移除旧连接。旧会话无权写入，迟到的断线保留新会话，场内恢复唯一替身。 |
| swapRoles | 重启后首个登录包选择主世界，确认两份原版状态。1 号重新接管原参局，10 秒撤离。返回后添加两个苹果，重复交还不能回滚苹果。空闲东场未核验前拒绝分配，通过场地核验后 3 号进局。此时 1 号照常操作主项目。 |
| swapRoles 死亡 | 堵住 3 号原位置，局内存盘只指向批准的备用点。战局生命归零，胸挂未带出。主项目人物仍存活，原物品保留并返回备用点。两场分别封存和回收。 |
| home | 再次启动，两个场地无残留，两个账号都能正常开容器。1 号仍持有两个新苹果，原包仅在 MCEFT 装备中，内含同一块 72% 电池。3 号 MCEFT 装备和仓库均空。 |

## 原点和备用点都要检查

2026-12-29 · [复核 #210](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/210) · [贴墙存档 #211](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/211)

在上面的 `swapRoles` 和 [C26](raid-field-restart.md) 的 `resumeCut` 使用相同夹具。没有额外客户端，也不读取真实玩家档。

1. 3 号原点为 (1.85, 80, 0.5)，朝向 90°。在 (2, 81, 0) 放石头，脚和头中心仍为空，但身体与石头有约 0.15 格重叠。253bfb9 加此夹具实测，进局后新增这块石头，主档与在线交还仍用原点，返回后身体和墙相交。
2. [站立空间检查](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostState.java)采用进入时角色的站立尺寸，同时检查边界、脚下支撑、中心净空、方块碰撞与液体。先放墙须拒绝进入，普通存取保持可用。撤墙入场再放回，存盘应使用 (0.5, 80, 0.5)，归零移动和跌落数据。已在局内的角色不随存盘换维度。
3. 封住备用点头部。触发全体保存，两次请求交还。只延期 3 号，压缩主档和备份逐字节不变，局内存取仍被拦截。同期 1 号移出苹果并保存，主档立即体现变化。
4. 夹具撤去备用点的石头，保持原点障碍。还回 1 号的两个苹果并重新保存。3 号原主档轮为备份，授权备用点可存可回，站立零相交，视角保持 90°。首次交还成功，第二次拒绝。重启复查下表。

仅在隔离试验服执行。无安全点时由服务端阻止该次写入，调用方须在恢复净空后重试。本组在同一连接上清障，未验证双点受阻期间注销、再登录前环境再次变化或设备断电。不能据此开放主服入口。

## C30 · 双点受阻时注销与再次登录

2026-12-29 · [#215](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/215) · [#216](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/216)

上面的 `isolate` 自动包含这一段。3 号留在主世界作为对照。1 号把副手的书改名为 `Latest`，立即接管战局。在下一次全体存盘前，夹具堵住原点和备用点的头部，1 号注销并重新连接。927c6fc 加夹具实测，首次位置仍发往 (−0.5, 80, 0.5)，副手已退回未改名的书。

| 检查顺序 | 必须看到的结果 |
| --- | --- |
| 刻意省略本次玩家档写入 | 只有较早的同账号文件，读取验证必须失败。原版物品和末影箱仍可用，原场内角色仍在 |
| 正常接管 | 隐藏主项目物品前，通过原版单人存盘路径写入本次凭据。读回账号、凭据、原位置和约定的冻结字段，全部吻合才接管 |
| 双点堵塞后注销 | 主档和备份保持原样。原参局只有一名离线角色，另一人及其背包不受影响 |
| 仍堵塞时再登录 | 在首次选择入世位置时复查，只收到拒绝连接提示，没有登录包、位置包、在线名册或世界实体。不通过登录后的传送补救 |
| 仅移开备用点障碍 | 首条位置消息直达 (0.5, 80, 0.5)，书名为 `Latest`，视角、经验、效果和物品保持原值 |
| 主项目正常存盘 | 改名为 `After`，主档不再含待交还标记。原点清障后仍从上次正常存档处登录。夹具移回原点并接回原参局，场内只剩一个控制者 |

[试验服入口](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PlayerBoundary.java)只保存目标账号。重连时只对带本次试验根标记的存档执行[入世检查](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/mixin/FieldLogoutMixin.java)。凭据只供核对存盘，不授予战局接管权。参局仍需验证账号、连接和场地批次。

这是一条专服同步验证路径，会在接管前增加一次玩家档写入和读回。正式服的负载预算、保存失败后的界面、公网断线提示，以及外部模组在玩家加载事件中自行修改的数据仍待验证。[C26 的中断](raid-field-restart.md)与这里双点堵塞的注销分开执行。

## 分开核对资产

[测试账号](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/BoundaryPlayers.java)以原版玩家计分模拟主项目的 100 币。MCEFT 使用[投保账本](raid-insurance.md)，只有此组夹具将电池基价指定为 23。一级 Prapor 按 21% 向上取整扣 5。价格由服务端提供，未修改常规试验定价。报价过期、旧请求重放和重开后历史费用另有[自动检查](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/InsurancePolicyTest.java)。金额和身份仅用于隔离验收。

| 最终只读检查 | 1 号 | 3 号 |
| --- | --- | --- |
| 原版计分 / 模式余额 | 100 / 15 | 100 / 20 |
| 原版生命 / 饥饿 / 总经验 | 13 / 11 / 31 | 15 / 13 / 33 |
| 原版背包 | 命名钻石 11、皮胸甲、书、苹果 2 | 命名钻石 13、皮胸甲、书 |
| 末影箱 / 药效 | 蜜脾 7、夜视 | 蜜脾 9、夜视 |
| 返回点 | 主世界原点位 (−0.5, 80, 0.5) | 主世界备用点 (0.5, 80, 0.5) |

独立解析两个压缩玩家档及只读 SQLite，检查模式库存中只含一个原包和一个对应电池，四份 PMC 结果、零活跃参局、无外键或完整性错误。模式物资没有原版物品转换路径。

## 生效范围

- [人物交接](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PlayerBoundary.java)按当前连接对象、账号、场地批次和参局进行。只在这组试验启用。校验进入条件，在控制期限制原版拾取、放入、扔出、交互、菜单、受伤及传送。动作用原版玩家和服务器方法触发，战局死亡由参局服务结算。
- [主项目状态](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/HostState.java)只冻结指定字段。普通存盘仍走原版写入路径，回到主项目不覆盖整份旧档。禁止带骑乘、睡眠、正在使用的物品、未清空的合成格或光标进入。测试只覆盖主世界生存模式以及受控的平坦返回点。
- Windows 11、Java 21.0.1、MC 1.21.1、NeoForge 21.1.265、Gradle 8.14。合成连接绑定内存通道，真实执行加入、刻更新、换维度、存盘与移除，出站包在序列化前截获。没有真实客户端确认、跨网延迟、主项目经济插件、第三方能力与直接改档实测。后续[整合包按键](pack-field-controls.md)、[专服进程中断](raid-field-restart.md)和[同刻撤离](raid-field-departure.md)已分开补测。[整合包专服](pack-field-host.md)补测标准存取、模组物品和第三方维度。双点受阻时的跨进程恢复另见 [C32](raid-blocked-restart.md)。模组私有能力与设备断电仍须验证，维持[主服接入停止条件](../docs/architecture/raid-runtime.md#入口断线与返回)。
