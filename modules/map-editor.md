# 开发服地图标注

管理员在现有地形上框选区域，玩家按地图名试走。模组只保存范围、连接和规则，不生成建筑，不传送角色。出生组与对侧出口的依据见[预研 17](../docs/research/17-map-exits.md)。两组、地图名、选区限制与示例时长是本项目的测试约定。

## 试建一条路线

客户端和服务端更新同版模组并重启。用权限等级至少为 2 的玩家进入目标维度，站在一块可向东走约 14 格的平地上。以下命令逐行执行，完成前保持站位。坐标相对当前脚底方块，保存时会转为绝对坐标。先建两个门区，再标注室外和一间屋子。

```text
/mceftmap new depot
/mceftmap a ~-1 ~ ~-1
/mceftmap b ~1 ~2 ~1
/mceftmap spawn west
/mceftmap exit west 4
/mceftmap a ~12 ~ ~-1
/mceftmap b ~14 ~2 ~1
/mceftmap spawn east
/mceftmap exit east 10
/mceftmap a ~-5 ~ ~-8
/mceftmap b ~23 ~8 ~9
/mceftmap room court outdoor
/mceftmap a ~3 ~ ~-2
/mceftmap b ~10 ~3 ~1
/mceftmap room hall indoor
/mceftmap a ~3 ~ ~-1
/mceftmap b ~3 ~2 ~
/mceftmap link front door court hall open
/mceftmap a ~7 ~1 ~-2
/mceftmap b ~8 ~2 ~-2
/mceftmap link light window hall court closed
/mceftmap a ~10 ~ ~-1
/mceftmap b ~10 ~2 ~
/mceftmap link side opening hall court open
/mceftmap check
/mceftmap save
/mceftmap close
```

执行 `/mceft enter`，看到会话已打开后执行 `/mceft map join depot`。从原地向东走，左上角区域应由 `court` 变为 `hall`，再回到 `court`。进入东门连续停留 10 秒即可完成测试。从东门出生则去西门停留 4 秒。脚底决定分组和撤离，眼位决定房间和环境声。未标注空间按室外处理。

每个玩家在同一场、同一地图上保留首次分组和最终结果。走出撤离区、离场、断线或换图都会中断读秒。离开地图测试用 `/mceft map leave`，查看坐标用 `/mceft map status`。直接执行 `/mceft map join` 仍会加入[内置步行路线](README.md#步行路线与测试撤离)。

## 编辑已有地形

下表各命令均以 `/mceftmap` 开头。A、B 两个方块都算在内，顺序不限。本人可见的线框和左上角图例随选点更新，关闭编辑时清除。

| 子命令 | 用法 |
| --- | --- |
| `list`、`open <名称>`、`new <名称>` | 列出、从磁盘读取或新建。地图名和各类标识均为 1 至 32 个小写英文字母、数字、下划线或连字符。地图名排除系统保留名 |
| `a`、`b` | 取脚所在方块。加 `look` 选取视线命中的 64 格内方块，也可写绝对坐标或相对坐标 |
| `spawn <组>`、`exit <组> <秒>` | west、east 各需一个出生区和一个出口。同组同类型重新标注会替换。出口按 1 至 300 整秒设置 |
| `room <标识> indoor`、`room <标识> outdoor` | 同名同类可追加多个长方体。先判室内，再取外接体积较小的房间。体积相同的同类房间不能重叠 |
| `link <标识> <类型> <区域甲> <区域乙> <状态>` | 两端必须是不同的已有区域，连接与两端的实际选区至少共面接触。door、window 可选 open 或 closed，opening 固定 open。同标识会替换 |
| `mark <类型> <标识> <预设>` | 在 A、B 之间登记刷新点或范围。支持 `loot`、`ai`、`surface` 和自定义类型。同类型同标识会更新原标注 |
| `show [页码]`、`remove <编号>`、`undo` | 每页 8 项，编号从 1 开始。删除后重新编号。保留最近 64 次标注修改，选点不占撤销历史 |
| `check`、`save`、`saveas <新名>` | 校验、保存、另存并切换至新名称。校验失败或原文件已被其他人修改时保留草稿。另存只允许使用新名 |
| `close`、`close discard` | 关闭已保存草稿，或明确放弃未保存的修改。断线、停服会清理个人草稿，离开前请保存 |

## 标注接触面

用 A、B 选择一段路面，执行 `/mceftmap mark surface road asphalt`，然后校验并保存。选区覆盖承重方块或脚底位置即可，较小的重叠选区优先。进入新场次或另存新名试走，用 `/mceft map status` 核对最近落脚。未标注时优先识别脚下覆盖层和方块标签。见[地表键与步态](../docs/research/19-steps-and-recordings.md)。

## 预留物资与 AI 刷新

在上面的建图示例执行 `check` 前加入下列命令。A 和 B 选在同一方块时只占一格。以下例子在屋内增加一处物资点和一片 AI 刷新区。

```text
/mceftmap a ~8 ~ ~1
/mceftmap b ~8 ~ ~1
/mceftmap mark loot shelf supplies
/mceftmap a ~4 ~ ~-1
/mceftmap b ~5 ~1 ~
/mceftmap mark ai hall patrol
```

- `shelf`、`hall` 是稳定标识。引用时使用类型和标识，列表编号会在删除后变化。标注可以和房间、其他刷新范围重叠。类型、标识和预设均遵守 1 至 32 位的命名规则。
- `supplies`、`patrol` 只是示例预设名。地图保存 `markerType`、`id`、`profile` 和方块范围。预设解析、刷新概率、数量和波次留给各自系统。当前不会生成物资或 AI。
- 服务端主线程在命名地图首次加载后调用模组实例的 `markers(raid, mapName, "loot")` 或 `markers(raid, mapName, "ai")`。返回值为 `Optional<List<MapLayout.Marker>>`。找不到对应场次和地图时返回空 Optional，已加载但没有该类型时返回空列表。使用当场固定的版本，列表不可修改。不要在每个游戏刻重复查询。
- 后续系统可以直接约定新类型，例如 `mark quest parcel first`。通用命令、存储和查询入口无需改动。旧图没有标注时仍然可用。

## 试听门窗变化

把 `door` 框在实际门、活板门或栅栏门上，把 `window` 框在实际玻璃或玻璃板上。每个框最多 64 格可动态更新，更大的门窗请拆为多个标识。多个通口可连接同一对房间。固定开口用 `opening`。

要听清单扇门的差异，可先把示例中的另一处固定开口改成关闭的门，或移除该标注。加入命名路线，在屋内原地执行 `/mceft map status`，开关门或移除部分玻璃，稍后再次查询。提示显示全图有开度的通口数量和当前位置的室外声目标权重。只要还有更强路径，关掉其中一扇门后，听感可能保持不变。百分比表示混合权重，不能直接换算为响度。

## 版本与边界

- 每张地图在同一测试场次首次加入时读取一次。其后编辑、保存或重新打开不会改变本场生效的内容。想马上试新版，可执行 `/mceftmap saveas depot_v2` 和 `/mceft map join depot_v2`。下一个 30 分钟场次首次加入旧名时会重新读盘。
- 服务端在世界存档的 `mceft/maps/<名称>.json` 保存版本 1 的 UTF-8 文件。最多 128 个选区，文件最大 64 KiB。方块范围下界包含、上界不含，`holdMs` 单位为毫秒。不同出生区、不同出口、出生区和对侧出口分别不能重叠。同侧出生区与出口可共用一个框。
- 保存使用同目录临时文件。新建依赖硬链接，更新依赖原子替换。不支持时会报错，草稿保留。并发保护覆盖同一服务端进程中的编辑者。外部程序直接改文件时应停服操作。
- 路线同步会剔除所有刷新标注。只有编辑者本人的草稿预览包含这些位置和预设。连接首次识别方块前使用初值。已加载区块中的门窗按场次独立采样，状态变化不改地图文件。详见[传播与局限](../docs/research/18-room-portals.md)及[复测清单](../tests/README.md#地图编辑与命名路线)。正式场次、共享或条件撤离与物资结算另行实现。
