# M3 · 联机 SCAV 物品移交

对应 [#206](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/206)。按[场地对照组](../docs/architecture/raid-verification.md)把[移交规则](raid-scav.md)接到独立页面。只在本机回环试验包启用，普通 JAR 不注册页面或协议。

## 复跑

使用 Windows、JDK 21、Minecraft 1.21.1 和 NeoForge 21.1.265。按[整合包检查](pack-check.md)准备模组副本、个人控制方案与离线构建缓存。每条命令选不同的新编号。脚本只读取原实例，在本地生成独立的昵称、档案、客户端目录、白名单和世界。

```powershell
python tools/check_scav_pack.py "<实例目录>" handoffsale --ending sell --size 1280x720
python tools/check_scav_pack.py "<实例目录>" handoffdiscard --ending destroy --size 1920x1080
```

[运行器](../tools/check_scav_pack.py)每次只用一个客户端。第一次执行 `scav`，断线并等待服务器落盘退出，第二次在同一份临时档和世界执行 `sort` 或 `scrap`。每阶段退出后只读检查 SQLite、原件、所有者、收件、操作次数及画面尺寸。

## 验证顺序

1. [服务端场景](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TransferTrial.java)先让 PMC 投保背包和电池，在转运仓死亡。在场次第 3 秒让该账号的 SCAV 按地图匹配。复查角色不同、原搜索进度不可见，重新搜索后取回原包。第 7 秒进入出口，第 17 秒完成快速撤离。此处使用受控场景和服务指令，联机页面从撤离后的档案接手。
2. 主仓 2 × 3 格，每格预放一组陶珠。选择 2 × 3 的原包转入，电池保持在包内。检查临时仓出现、Esc 和切回宿主背包不能跳过整理、服务端拒绝提前完成及查收回保。未腾格直接存入失败，物品和版本不变。
3. 在选择销毁原包及其内容的确认框断线。试验客户端把本次模拟请求和临时确认留在试验目录。重启后仍在临时仓，原确认已消失。以新连接重发上次的确认，核对旧版本和旧确认分别被拒绝。另在服务端检查其他连接的页面标识、跳号和逐包重发。选中主仓六组陶珠移到临时仓，先存入背包，再选择销毁六组陶珠，取消一次后重新确认。
4. 核对已经移走的包和电池不在剩余清单中。对剩余胸挂、两件陶珠和水壶先取消销毁，再分别测试出售或确认销毁。重复提交应当只读原回执。整售按本场每个实物 1 单位计价，4 单位货款在 72 小时内可领。重复领取只加一次，销毁没有货款。
5. 两条路线均检查五次写入，所有参与者有终态，主仓只留原包和包内电量 72% 的原电池。投保物已被 SCAV 带出，无第二份回保。另一名 PMC 留在服务端作为固定对照。双人争用、强停边界与正式回保规则见[服务层用例](raid-scav.md)和[回保检查](raid-insurance.md)。

## 边界

- [移交请求](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TransferWire.java)只传本次连接的页面标识、序号、修订、操作、所选实例和必要的确认信息。角色、物品内容、去向、金额由[服务端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TransferDesk.java)与既有库存服务决定。单次最多选择 128 个实例，不同时提交容器和子件。
- [回放](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TransferExercise.java)点击[页面](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/TransferScreen.java)绘制后的实际区域。错误请求和重发另走网络。客户端保留个人控制配置，等待原版登录通知自然消失后截图。
- 这里只验证隔离试验模板、一个主仓分区和固定计价。主项目角色的背包与末影箱沿用场地检查。正式经济、通用多分区界面、人工手感、外网和线上部署仍未验证。
