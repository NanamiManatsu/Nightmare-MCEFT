# M3 C3　同账号换 SCAV 与撤离移交

2026-12-27 · [#126](https://github.com/NanamiManatsu/Nightmare-MCEFT/issues/126) · [原局对照组](../docs/architecture/raid-verification.md#65同一背包和同一条路线) · [PMC 结果](raid-campaign.md)

## 如何复跑

Windows 11、JDK 21.0.1、Gradle 8.14、NeoForge 21.1.265。在 [modules](../modules/) 内执行。只用临时目录的 [v5 库](../modules/src/admission/resources/mceft/scav-v5.sql)，不会升级 v1 至 v4 存档。

```powershell
.\gradlew.bat --offline admissionTest --tests '*Scav*' --tests '*Handoff*' --rerun
.\gradlew.bat --offline check jar
```

362 项通过，常规 271、独立服务 91，新增 18 项。常规 JAR 共 218 个条目。扩充 `verifyModJar` 排除检查，试验代码、SQL、私人按键均未入包。

## 同一人、同一场、两份参局

1. 甲的 PMC 已得 250 经验，被击倒时背着包。安全箱回到自己的装备栏，包和电池留在死亡坐标。甲以 SCAV 匹配时只能提交地图和请求号，服务端查已核验场地、开放时间、剩余时间、空位、冷却和未清移交。
2. 命中原局时，场次、时钟和地面物品沿用原值。新的参局 ID、角色、胸挂、经验和搜索进度与 PMC 分开。即使连接和场地都没变，旧 PMC 身份或缺少参局 ID 的搜索、拾取也会被拒绝。场地监听随角色和连接切换。
3. 包还在时，先只看到外层。重新搜索到 72% 电池后，甲可带原包撤离。SCAV 经验为 0，16 秒完成出口，判为匆匆逃离。PMC 仍记录死亡与 250 经验。另一次由乙先带出，甲回原地看不到包，不能再拾取。SCAV 正常生还另记 0.01 信誉增量。
4. 两个账号同时尝试最后一席只成功一次。重试不会生成第二份物资。离线被击倒的 SCAV 也留下可搜物品，迷失的 SCAV 不进入移交。以上见[匹配和身份测试](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/ScavMatchTest.java)。

## 整理、整售与销毁

| 初始条件 | 操作与结果 |
| --- | --- |
| 主仓全满 | 批量移交背包及一件胸挂内物品。两件都进临时仓，包内层级和电量不变。战局回收并重启后仍强制先整理。不能切回整备、重新建局或整售 |
| 清理临时仓 | 可以把仓库物品移到整理区腾格。一次选择中只要有一件无法存入，整次移出回滚。选择销毁时只接受本人在当前连接、当前版本确认的那一批 |
| 主仓剩一格 | 两件中一件入仓，一件进整理区。清空后只出售留在 SCAV 身上的胸挂和其他内容。已转入物品与已销毁物品都不重复计价 |
| 请求重放 | 重发原请求只读回原结果，换内容、跨账号、父子同时选中和旧版本都不能提交。取消、重连和重启均撤销未提交的确认，不代替同意销毁 |
| 正额货款 | 一次性产生一笔 72 小时附件。截止前 1 秒可以领取，恰好截止拒绝未领请求。重发领取只返回原回执，隔离余额只增加一次 |

[移交测试](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/HandoffTest.java)和[强停测试](../modules/src/admissionTest/java/io/github/nanamimanatsu/mceft/storage/ScavCrashTest.java)还在新身份入场、离场、临时仓移物、写回执、回包前和领款六处终止子进程。恢复后检查唯一实物、待移交版本、附件和余额。未提交的动作可以再试，已提交的动作不重新执行。

## 参数与边界

- [身份与冷却样本](../docs/research/07-scav-profile.md)支持普通基础 1,500 秒与向下取整的信誉档位。再次核对本地全局配置的 −7 至 +6 档，−0.01 为 1,875 秒，0 为 1,500 秒，+6 为 600 秒。按[本服规则](../docs/design/scav-profile.md)从首次结算时计，整理和断线不重置。仅接普通生还增量，未接全套信誉来源、藏身处加成和人物成长。
- [移交与出售样本](../docs/research/05-raid-outcomes.md#转移出售与整理栏)支持剩余物子树与 72 小时货款。[强制整理](../docs/design/raid-outcomes.md)是本服约定。固定胸挂和三件物品是无勾测试输入，按每个实物单位 1 计价，仅核对归属和重复支付。未确定正式模板、价格、生成率或界面。
- [匹配窗口](../docs/design/matchmaking.md)尚待地图验证。这里用 30 秒仓库场、3 秒开放、至少剩 10 秒、1 个来客位。没有可用场地就向主机返回需新建场次，不会生成新局或消耗冷却。未验证长局、真实排队、AI 补位、组队、保险与私人服务器联机。
- 本轮使用服务试验和临时档案，未启动 Minecraft 客户端或正式包。无运行文件替换、重载或部署。
