# M3 C29 · 玩家档写入中断

2026-12-29 · [#213](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/213) · [人物隔离](raid-player-boundary.md) · [战局与场地](raid-field-restart.md) · [整合包副本](pack-field-host.md)

## 要区分的两次保存

[C26](raid-field-restart.md) 已经保存场地、两名合成玩家和战局控制标记。C29 随后在同一个试验专服子进程里让 1 号再保存一次。第二次通过 `NeoForgeData` 带入只用于判错的 `mceft_fields_uncommitted` 标记。原版玩家档仍应指向主项目，主项目计分仍为 100。中断发生在替换主档之前，重启时选错文件，即使物品恰好相同也会因读到这个标记而失败。

| 写入阶段 | 停止时的目录 | 首次重启必须观察到 |
| --- | --- | --- |
| `partial` | 通过原版 NBT 压缩流向该账号新建的临时档写到 128 字节后停止。主档和备份都在 | 临时档以提前结束报错，两份已提交文件逐字节不变，从主档恢复 |
| `ready` | 完整压缩流已关闭，尚未替换主档 | 新文件能解析出标记，主档和备份不变，主档优先 |
| `backup` | 临时档写完。夹具保留旧备份，把主档移动到备份位置后停止 | 主档缺失，当前备份与停止前的主档完全相同。原版读取备份，临时档即使完整也不能接管 |

第三行模拟原版两次更名之间的文件布局，不声称拦截到了操作系统内部的更名指令。保留文件只用于比对，恢复逻辑不把它们写回玩家目录。`partial` 只接受明确的文件提前结束异常，含 Minecraft 包装的同一原因。其他读取错误仍失败。

## 独立复跑

JDK 21，Windows，Minecraft 1.21.1，NeoForge 21.1.265。只使用 [runFieldServer](../modules/field-probe.gradle) 建立的新目录、合成玩家和回环专服。专服检查运行目录、线程、世界、两条内存连接与控制者。[写入夹具](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/PlayerWriteCut.java)只在这次保存期间对目标玩家生效。所有临时文件必须是该账号的全新文件，且位于本次试验玩家目录。

从仓库根目录执行。每组用一个新代号。失败时保留现场并换新代号重试。

```powershell
Set-Location modules
foreach ($route in 'active partial', 'settled ready', 'death backup') {
    $point, $writing = $route.Split(' ')
    $trial = [guid]::NewGuid().ToString('N')
    foreach ($step in 'cut', 'resumeCut', 'auditCut') {
        $extra = @()
        if ($step -eq 'cut') { $extra = @("-PfieldCut=$point", "-PfieldWrite=$writing") }
        .\gradlew.bat --offline runFieldServer "-PfieldCase=$trial" "-PfieldStep=$step" @extra
        if ($LASTEXITCODE -ne 0) { throw "保留现场 $trial $point $step" }
    }
}
```

整合包服务器按 [C28 的校验条件](pack-field-host.md) 指定实例，`$instance` 为原实例目录。从仓库根目录启动，工具自动建立隔离副本，不启动图形客户端。

```powershell
foreach ($route in 'active partial', 'settled ready', 'death backup') {
    $point, $writing = $route.Split(' ')
    $trial = [guid]::NewGuid().ToString('N')
    py -3 -B -X utf8 tools/check_field_host.py $instance $trial --cut $point --writing $writing
    if ($LASTEXITCODE -ne 0) { throw "保留现场 $trial $point" }
}
```

## 判断通过

- `cut` 必须有指定阶段、退出码 73、`cut.witness`、`cut.ready`、`cut.write` 和两份保存前的对照文件。只有 `cut.ok` 不能说明恢复成功。
- `resumeCut` 在任何玩家登录前核对指定临时档和两份基准文件。检查首个登录维度、视角、生命、效果、经验、计分和物品。1 号读秒存活则接回原参局，已终结的角色不得复活。3 号同时作为非参局对照，随后交换角色。
- `auditCut` 核对两名玩家回到主项目后的新进度和场地回收。另检查两份主档及备份没有临时标记，库中 4 份 PMC 结果、0 个活跃参局、2 个回收场地、唯一 5 币保费。存活带出时原包内是同一块 72% 电池。死亡时原包封存，只有投保的电池进入回保批次。

## 本轮记录

精简专服 `b213b` 与整合包副本 `h213e` 在 5 秒读秒处留下 128 字节残片，从主档接回并完成原参局。整合包副本 `h213b` 在撤离结算后留下 1322 字节完整临时档，`h213c` 在死亡结算后留下 1324 字节临时档和有效备份。两组均没有读取未提交标记，场内也没有复活。字节数仅为本次观察，不作为其他构建的固定参数。

最初两次检查残片时，测试器只捕获普通读取异常，漏掉包装了提前结束异常的 Minecraft 报错。保留失败目录，补齐分类后从新目录重跑。额外核对主档时使用完整的账号 UUID 和固定后缀，避免尾号恰好相同的随机临时文件被算成主档。

这里没有试图恢复未提交的数据。测试只覆盖已有基准存盘后又开始的一次玩家档写入。设备掉电、存储控制器缓存、两份已提交档都损坏、未保存的世界、未提交的战局事务和外部模组私有文件都不在此结论内。普通模组 JAR 不含中断入口。
