# M3 C13 · 从装备位拖出容器

2026-12-27 · [#145](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/145) · [运行环境](pack-check.md) · [仓库其余交互](pack-inventory.md)

## 复现与定位

用魔暗正式包 1.0.0 副本，单个发行客户端、开发专服和无管理权限的临时账号。Java 21、MC 1.21.1、NeoForge 21.1.265。测试工具独立加载。普通 JAR 的旧版指纹为 `157dc9efd0961a98bb1304d42602a76ea5b696cdabc22a544bb0d137f07ae536`。

[满仓夹具](../modules/src/packFixture/java/io/github/nanamimanatsu/packfixture/FullStash.java)在 10×12 网格中竖放 60 个 1×2 的满水壶。装备背包与安全箱，预先将 72% 电池放入背包。总共 63 个实例。用同一输入驱动测试旧版，在 1280×720 看到了两处问题。

1. 满仓时 Ctrl 左击已装备背包，未显示空间不足提示。Ctrl 左击电池有提示。前者直接请求卸下，跳过了客户端空位检查。
2. 首次拖电池到安全箱再拖回均成功。依次将左上三瓶水移入背包。仓库此时空出 3×2，版本为 5。普通左键从背包图标左下角拖回仓库，装备位只出现选中框。尚未按 R，回放便在拖动状态检查处失败。停服回读仍为版本 5。[界面](../modules/src/main/java/io/github/nanamimanatsu/mceft/StashScreen.java)原先只记录从网格开始的拖动。

## 修复与验证

装备图标按下时，将图标内的位置映射至物品真实占格。移动达到原有 5 个逻辑像素阈值后才进入拖动。按 R 连同抓取点一起旋转，图标随鼠标移动，无边框。原装备位显示红色或绿色轮廓，原容器内容保留至服务器确认。只点击时在松开后处理单击或双击，右键仍打开菜单。卸下前检查主网格能否按正常或旋转方向放入。最终位置和版本仍由服务端验证。未改协议、物品容量、存档或局内安全箱规则。

[物品表](../modules/src/main/resources/mceft/items.json)中安全箱的**外形为 2×2，内部为 3×3**。判断整包放入时使用内部尺寸。抓住 2×3 背包的左下角，对准箱内左下格时包的左上角落在首格。将同一个抓取点对准首格则会越过上边界。

| 服务器版本 | [回放](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/StashPlayback.java)核对项 |
| --- | --- |
| 0 | 满仓 Ctrl 点击装备图标和电池分别提示空间不足，均不写入 |
| 1 至 5 | 电池首次双向拖放，三瓶水入包，保持电量 |
| 6 至 8 | 从装备位第一次将整包拖进安全箱，包栏收起，安全箱上移。Ctrl 从新位置回仓，自动转向后重新装备 |
| 9 至 13 | 整包从装备栏拖到仓库左上，按 R 从无效变为有效，松开前仍在身上。确认落在 (0,0) 并旋转 90°。重新装备并依次还原水壶 |
| 13 不变 | 双击查看空间、右键查看菜单。越界放置、Esc 取消、右键取消都不改变库存 |
| 14 | 安全箱从装备位放入背包 (1,0)。再拖背包到内层安全箱被拒绝。浮窗内 Ctrl 点击电池仍提示满仓 |

## 复跑

按[环境说明](pack-check.md)配置正式包实例目录。每次使用新编号，两组分别使用相同尺寸的无 MCEFT 基线。按顺序启动，任意时刻只有一个客户端。

```powershell
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE b13hd --size 1280x720
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE slot13hd --size 1280x720 --baseline b13hd --equipped
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE b13fhd --size 1920x1080
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE slot13fhd --size 1920x1080 --baseline b13fhd --equipped
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE stash13hd --size 1280x720 --baseline b13hd --inventory
```

本次测试采用 C12 的两个同尺寸基线。修复后的普通 JAR 为 `69ea28e3bf66d45673c42b0864b3a03773edb4c8851d607e8fd4354902e008f1`。两种尺寸的 34 步记录相同，各检查了 7 张关键截图的像素尺寸。关服回读版本 14，原 63 个 ID 各一份，只有安全箱从装备位转到包内，其余位置与剩余量和初始状态一致。102 个按键映射与基线相同。原 C12 回放另在 1280×720 复核。

Java 21 执行 `test --rerun check jar`，设置 `MCEFT_TEST_OPENAL=true`，517 项通过。只用本地副本、匿名身份和游戏内回调。物理键鼠、双人场景、其他模组专项与服务器实装另验。未部署，不需迁移数据。复测仅需更换同版配对构建并重启测试进程。
