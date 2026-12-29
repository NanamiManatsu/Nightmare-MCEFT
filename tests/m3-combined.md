# M3 联合复测

2026-12-29 · [#218](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/218) · [M3 清单](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/103)

## 检查目的

把单独通过的改动放进同一份试验构建。入口不同，登录的本地账号、通信和盘点方式也不同。

| 场景 | 交叉检查 |
| --- | --- |
| [单人操作](pack-field-controls.md)、[落地](pack-jump.md)和[按键](pack-editors.md) | 个人键位 P，开包停步，正确纸图与指南针，资源重载时保留装备和动作。核对[独立播放](crawl-audio.md)的实录命中、静音和清理 |
| [维护](raid-maintenance.md) | 仅有进行中战局的主机处理公告。未发布时画面没有公告，已发布时保留不足 10 分钟的原截止，离场后清空 |
| [SCAV 移交](pack-scav.md)与[回保收件](pack-returns.md) | 各自注册通信，满仓后关服重启，重新登录后先处理临时仓。检查原包、72% 电池的归属和交易次数 |
| [原角色接管](raid-player-boundary.md)、[模组物品](pack-field-host.md)与[玩家档中断](raid-field-write.md) | 接管前原生写盘、受阻时暂停保存与专门的写入中断试验都经过同一套存盘拦截。核对物品、名字、备份和首次合法落点 |

## 怎样复跑

Windows x64、JDK 21、Gradle 8.14、Minecraft 1.21.1、NeoForge 21.1.265。先按[基线说明](pack-check.md)和[个人按键](motion-input.md)准备离线依赖、魔暗正式包 1.0.0 与个人测试选择。下列命令从仓库根目录执行。`MCEFT_PACK_INSTANCE` 指向原包，只读。录音取自本机已经准备的启用目录、备用目录与索引。单次运行选用全新的小写代号，基线通过后可按分辨率复用。

```powershell
$env:MCEFT_TEST_OPENAL = "true"
$env:MCEFT_TEST_FIELD_AUDIO = (Resolve-Path dev-assets/audio/active).Path
Push-Location modules
try {
    .\gradlew.bat --offline fieldCheckJars test --rerun admissionTest --rerun motionTest --rerun peerTest --rerun check jar verifyModJar
} finally {
    Pop-Location
}
py -B -X utf8 tools/check_pack.py $env:MCEFT_PACK_INSTANCE clean218 --size 1280x720
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE s218a --baseline clean218 --navigation depot --editors --recordings --jump
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE s218b --baseline clean218 --maintenance cutoff
py -B -X utf8 tools/check_scav_pack.py $env:MCEFT_PACK_INSTANCE s218c --ending sell --size 1280x720
py -B -X utf8 tools/check_return_pack.py $env:MCEFT_PACK_INSTANCE s218d --size 1920x1080
```

以上每次只开一个客户端。涉及重启时，先退出上一个客户端，再用同一份临时身份和副本重新连接。下面四次只开试验专服。中断命令限定在新建的试验路径中，不能用于运行中的主服。

```powershell
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE h218a
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE h218b --cut active --writing partial
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE h218c --cut settled --writing ready
py -B -X utf8 tools/check_field_host.py $env:MCEFT_PACK_INSTANCE h218d --cut death --writing backup
```

验证[重接与异场提示隔离](pack-rejoin.md)时需要两名客户端。一个留守主世界，另一个入场并断线。第二场互换职责。先关闭其他副本，再执行下列命令。

```powershell
py -B -X utf8 tools/check_field_pack.py $env:MCEFT_PACK_INSTANCE s218e --baseline clean218 --pair rejoin --maintenance short
```

## 复测记录

- 离线 JUnit 共 598 项。通用 292、入场及存储 163、动作 98、联机 45。无失败、错误或跳过。常规 JAR 共 232 项。试验代码留在本地试验构建中，仓库已归档的录音测试包版本不变。
- `s218a` 复用同尺寸干净基线。两次装载录音库，612 条录音，124/140 组，14 组环境音。8 次有效接触都命中录音且因静音未排队。指南针从 4 换到 6，清除后重新分配。离场后恢复主世界按键和显示。
- `s218b` 在出口外等到 30 秒截止。首次画面剩余 30 000 毫秒，最后一次 50 毫秒。两名幸存角色生还，离场公告归零。
- `s218c` 先由 PMC 死亡，再由同一账号的 SCAV 捡回原包，在 17 秒撤离。核对 10 张界面的尺寸及两次关服后的数据库。临时仓清空，仓库中原包和电池各一，另售的剩余物品只有一笔 4 ₽ 测试货款，未再产生回保。
- `s218d` 在附件到期前 1 秒领取电池，满仓后退出。重启时附件已到期。先恢复临时仓，未领取的背包不能再领。8 张界面尺寸通过，数据库只有一笔领取，未产生出售货款。
- 上述四个副本分别与本地构建对比两份客户端试验 JAR，逐字节校验一致。只读复查每个数据库的完整性、外键、活跃参局和场地回收。另查看装备页、指南针快捷栏、货款和临时仓截图。没有以截图尺寸替代界面手测。
- `h218a` 正常启动三次。模拟原生存盘未写入、两个返回点都被堵和清障后首次登录。主档与备份保留原物品，后续常规改名有效。另核对两份模组物品、末影箱、位置及活动效果。
- `h218b` 在役角色保存时只写出 128 字节，重启后接回原参局。`h218c` 在撤离后写出 1 384 字节，主档尚未替换。`h218d` 在死亡后留下 1 383 字节新档，主档被移到备份。完整临时档都能解出本次未提交标记，恢复后的角色均未携带该标记。字节数仅记录本次样本。
- `h218a` 至 `h218d` 合计 12 次专服启动。每份副本各读两人的主档和备份，合计 16 份。每库 4 份结果，2 场已回收，投保只扣一次。死亡样本的包留在场内归档，电池单独回保，其他样本均由原包带出 72% 电池。
- `s218e` 核对同版两个客户端。第一场重接后提示还剩 24.35 秒，12.75 秒时已走完出口读秒。第二场互换职责，另一名角色在断线期间于 12.65 秒撤离。主世界一方可用原背包、地图和快捷栏。两场 4 份独立回执，均解除维护并回收场地。双方回到主世界后公告消失。

## 仍需单独确认

整合包专服的 YSM 原生库仍报告错误 54，外部版本检查偶有连接或 TLS 超时。此次只验证其余试验流程。未核对第三方私有角色数据、设备断电、真实服务器停机和公网时延。自动脚本不能代替实体键鼠、头戴耳机听感及操作手感验收。试验需两端重建并重启，只使用临时目录，不向原实例安装或发布。
