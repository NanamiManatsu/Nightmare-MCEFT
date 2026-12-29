# M3 · 回保收件和到期

[联机收件 #208](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/208)沿用[回保核账](raid-insurance.md)与[强制整理页](pack-scav.md)，检查[收件规则](../docs/design/quests-mail.md)中的部分领取、过期及断线恢复。只用本地试验账号和回环专服，服务端安排死亡和投递，实际客户端从登录开始。

## 复跑

使用 Windows、JDK 21、MC 1.21.1、NeoForge 21.1.265 和[同一整合包基线](pack-check.md)。设置 `JAVA_HOME`，下列每次运行使用不同的新编号。工具复制模组，核对副本与个人控制方案。每个阶段只开一名客户端，退出并关服后才允许进入下一阶段。

```powershell
py -3 -B -X utf8 tools/check_return_pack.py "<实例目录>" maildirect --direct --size 1280x720
py -3 -B -X utf8 tools/check_return_pack.py "<实例目录>" mailfull --size 1920x1080
```

[脚本](../tools/check_return_pack.py)每阶段结束后以只读方式检查 SQLite、参与者、原件、领取回执、临时仓和操作记录，同时检查预期截图。分辨率用于核对按钮、物品图标与文字，模拟点击由[本地回放](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ReturnExercise.java)走实际绘制的区域。

## 场景

[测试场次](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ReturnTrial.java)让甲以 Jaeger 分别投保帆布背包及其 72% 电池，甲死亡后无人带出。关局封存原件，收件页在实际发信前为空。专服用独立时钟模拟停机后补寄，发信时刻设在关局后 3 小时，等待抽取仍为 1–2 小时。实际投递后保管 24 小时。乙看不到甲的邮件，知道批次也不能请求预览。界面时间以客户端本地时区显示，截止以服务器秒数为准。

| 入口 | 操作 | 判据 |
| --- | --- | --- |
| 两组共用 | 截止前 1 秒查看，拒绝错误批次，全选预览后取消，重放取消前的确认并刷新 | 不生成领取回执。显示 2 件，截止不变。背包与电池分别可选 |
| `postal` | 空仓全选预览，取消后只领取电池，再选背包，在确认框打开时推进至截止 | 初次合计 1 件入仓、1 件溢出。电池单领入仓。第二次确认收到过期提示，原包留在封存区 |
| `mail` | 主仓 2×3 格已满，全选时 2 件溢出。只领取电池，在临时仓断线停服 | 仅电池的领取成功，6 组陶珠未动。共 1 条领取记录，1 条移交操作 |
| `reclaim` | 同一档案在截止时重启，尝试 Esc、宿主背包、提前结束和 SCAV 领款。腾格，存回电池，确认清掉陶珠，返回收件箱 | 只能先整理。最终 4 条移交操作，已领 1 件、过期 1 件。电池仍是原件且电量 72%，没有整售货款 |

## 边界

- [库存服务](../modules/src/admission/java/io/github/nanamimanatsu/mceft/storage/InsuranceMail.java)只查询当前收件人的可领原件。已领、过期只返回数量，未寄出不列入。邮件按截止时间排列，逐批预览。每次最多选 128 件。按所选顺序使用与最终入仓相同的试放规则。取消和预览不改库存，确认在同一事务内重查资格、时间、仓库版本和试放结果。
- [网络请求](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ReturnWire.java)不含价格、时钟、角色或背包快照。[服务端](../modules/src/fieldProbe/java/io/github/nanamimanatsu/fieldprobe/ReturnDesk.java)保留所选实例和领取命令。确认只能使用当前预览。整理期间不进入收件页，完成后更换页面标识。重复确认和跨账号请求分开验证。
- [服务测试](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/InsurancePreviewTest.java)覆盖多人、两位承保商人、同一原件竞争、整批失效、腾格后的预览与重启。沿用既有强停和恢复用例。这里未接正式商人、任务、经济、社交消息、定时调度或上线入口。人工点击、跨网延迟和真实时间长期运行仍需另验。
