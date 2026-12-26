# Nightmare-MCEFT
魔法少女的暗梦无归下属搜打撤项目开发仓库

## 常用入口

- [项目方案](docs/PROJECT.md) · 玩法定位、主项目边界、工程现状和下一步
- [系统总表与开发顺序](docs/architecture/systems.md) · 各系统负责什么、已经验证到哪一步、怎样接通连续两局
- [开发目标清单](docs/ROADMAP.md) · 短期双人原型、长期联机玩法与发布验收
- [协作规则](AGENTS.md) · Issue 认领、开发验证、PR 与发布流程
- [合并记录](CHANGELOG.md) · 按日期查找已合入主分支的变更
- [正式服发布说明](RELEASE.md) · 查看当前部署版本、更新内容和热修

## 仓库导航

| 目录 | 用途 |
| --- | --- |
| [docs/research/](docs/research/) | 技术预研 |
| [docs/design/](docs/design/) | 玩法设计 |
| [docs/architecture/](docs/architecture/) | 系统架构 |
| [docs/decisions/](docs/decisions/) | 技术决策 |
| [modules/](modules/) | 工程模块 |
| [artifacts/](artifacts/) | [含音效的测试包](artifacts/mceft-0.1.0-SNAPSHOT-private.jar) · [下载和校验](modules/README.md#本地音效和私用构建) |
| [content/](content/) | 游戏内容 |
| [tools/](tools/) | 开发工具 |
| [tests/](tests/) | 跨模块测试 · [两份整备档共同建局](tests/raid-admission.md) |

## 从这里开始

首次参与请先看[项目方案](docs/PROJECT.md)。搭建环境请看[工程说明](modules/)，设计原型请看[物品与档案预研](docs/research/01-inventory-raid.md)及[双人验收场景](tests/)。
