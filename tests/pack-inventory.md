# M3 C12 · 正式包仓库鼠标回放

2026-12-27 · [#144](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/144) · [#52 单客户端验收](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/52) · [运行时模组和已知限制](pack-check.md)

## 路线

接续 C11。每个尺寸单独准备一对干净副本，先跑基线，再用普通 JAR 进入整备。一次只开一个发行客户端和一个本机开发专服。主项目使用它原有的按键，未改玩家设置。此次没有进入动作试验场。

1. 按 4 选第四格，T 开聊天，Esc 关闭。检查光标、R、E 和原版背包。进入整备后按 1、T，原版选中格保持不变，聊天没有抢走屏幕。退出后再按 1 和 T，选中第一格，聊天恢复，R 和 E 再按原方式工作。
2. 先旋转原背包。鼠标停留在电池上，检查悬浮目标。单击只留下物品 ID。右键只弹菜单。300 毫秒内两次左击同一件物品，普通物品出现详情，容器打开空间。在仓库、装备图标、装备背包的格子及浮窗内分别检查适用的操作。点开内层安全箱时原背包窗口保留。
3. 没有可装入的装备容器时 Ctrl 点击水壶，检查无空间提示。依次用右、左 Ctrl 拖放 8 颗陶珠。两次默认都选 4。第一次取消，第二次确认，再合回原堆。按下 Ctrl 左键直到松开前，水壶仍在仓库。用左右 Ctrl 完成整件和整堆往返。
4. 左右 Alt 分别装备和卸下。带着电池的背包从仓库拖到装备栏，停留检查绿色预览和归属，松开后才确认。放入安全箱，移动浮窗，尝试把安全箱放进自己，保持无效且不改版本。经浮窗把两件物品移回仓库。
5. 右键使用水壶，默认选中全部 60。输入 20 并确认，下次默认选中剩余的 40。重载客户端资源后再打开背包、水壶和右键菜单，检查数量与交互。

[鼠标驱动](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/StashMouse.java)调用这个客户端的移动与按键回调，限定在发出鼠标事件期间为当前窗口提供单个修饰键的按下读数。没有给操作系统发送输入。[脚本](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/StashPlayback.java)在读取回包和等待渲染后再推进。[只读观察](../modules/src/packProbe/java/io/github/nanamimanatsu/packprobe/StashRead.java)核对项目自己的界面和库存快照，不直接写入游戏状态。输入合成与键盘硬件、长按、失焦恢复仍需分开验证。

## 复跑

先按[副本说明](pack-check.md)配置本地环境。每个代号只使用一次。输入参数 `--inventory` 需要对应基线。[界面收尾](gear-interface.md)增加详情缩放、容器菜单和四种穿戴画面，当时为 69 步、15 张关键画面，最终版本 30。[快捷栏](quick-slots.md)增加分配、换键、使用和失效检查后为 88 步、18 张关键画面，最终版本 38。原 C12 数据见下表。

```powershell
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE clean720 --size 1280x720
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE stash720 --size 1280x720 --baseline clean720 --inventory
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE clean1080 --size 1920x1080
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE stash1080 --size 1920x1080 --baseline clean1080 --inventory
```

| 分辨率 | 进入、退出和按键 | 整备回放 | 停服后读档 |
| --- | --- | --- | --- |
| 1280×720 | 通过 | 50 步，含资源重载 | 版本 6 → 24 |
| 1920×1080 | 通过 | 50 步，含资源重载 | 版本 6 → 24 |

[存档检查](../modules/src/packFixture/java/io/github/nanamimanatsu/packfixture/PackFixture.java)核对最终版本与物品归属，回放逐步核对回包。六个原始物品 ID 仍然各一份。水壶余 40，耐久 100。陶珠合回 8 颗，电池 72%。最终水壶、陶珠、电池、安全箱、胸挂、背包均在仓库首行，左边界从 0 开始依次为 0、1、2、3、5、8。试写校验时曾预期背包回到第三行。核对服务端顺序后确认首行右边有两列足够放下背包，已修正试验预期。

## 保留项

- [#48](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/48) 的三种入口完成程序复测。[#50](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/50) 的整堆往返、拆分和取消通过。没有装备可用容器时的提示与仓库 120 格全部用尽是两个场景。后者、由装备槽直接拖出以及包和安全箱之间的首次反向拖动交给 [#145](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/145)。
- 此处的按键只涉及主项目与整备。副本静音。重载后验证操作、反馈和物品状态，未评估全部贴图、音频和硬件输入。YSM 在开发服的错误 54 仍在，模型同步未验收。未运行外网正式服，也没有启动第二个客户端。
