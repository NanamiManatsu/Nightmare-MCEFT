# 开发工具

存放配置校验、内容编辑和测试辅助工具。每个工具记录运行环境、输入、输出及调用示例。

[check_pack.py](check_pack.py) 在 Windows 上按本地分发创建一次性副本，先跑无 MCEFT 的基线，再核对配对构建。环境、命令、结果和限制见[整合包验证](../tests/pack-check.md)。`--inventory` 的复跑步骤见[整备鼠标回放](../tests/pack-inventory.md)。`--equipped` 复测[已装备容器和满仓](../tests/pack-equipment.md)。`--duo` 专用于[同服交替整备](../tests/pack-duo.md)。三项分开运行。

[check_field_pack.py](check_field_pack.py) 复用基线和隔离副本，验证[单人入局和按键交接](../tests/pack-field-controls.md)。用 `--revisit` 和 `--without-maps` 分别验证[旧地图和无导航模组的环境](../tests/pack-navigation.md)。`--pair rounds` 和 `--pair apart` 用于[双人场地](../tests/pack-peers.md)。这两种双人路线可加 `--observe` 比对[实际旁观姿态](../tests/pack-observers.md)。`--pair rejoin` 用于[交替入场和重接](../tests/pack-rejoin.md)。`--navigation bare`、`wrong`、`depot` 分别检验[三种随身导航条件](../tests/pack-paper.md)。单人回放也检查[主项目玩法提示](../tests/pack-host-ui.md)，`--without-host-ui` 仅在副本去掉魔法、核心及审判三个模组。

在 `--navigation` 的单人流程上加 `--editors`，检查[工程模组按键、鼠标和资源重载](../tests/pack-editors.md)。可选 `--recordings` 从开发目录加载本地录音。副本保持静音。

单人 `--navigation` 可加 `--jump`，通过[联机动作回放](../tests/pack-jump.md)核对起跳与开包。[逐刻核对工具](verify_field_jump.py)由回放脚本自动调用。

[姿态计时](verify_pose.py)读取单人试验场的按键、服务端和渲染记录，分开核验长短按、滚轮与连续侧倾。输入和单位见[操作步骤](../tests/pose-timing.md)。
