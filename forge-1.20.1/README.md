# ChatPrefix Forge 1.20.1 — 聊天前缀与维度标签模组

ChatPrefix 的 Forge 版本，功能与 Paper 26.3 版对应（见仓库根 README）：

* op 用指令给玩家分配聊天前缀，支持 `&` 颜色代码与 MiniMessage 标签（含 `<rainbow>` 彩虹）。
* 所有玩家显示所在维度标签（主世界 / 下界 / 末地 / 自定义世界）。
* 称号池（`titles.json`）+ 玩家自切换称号（`/cp titles`、`/cp use`）。
* Tab 列表与头顶名牌前缀同步（计分板队伍 prefix，`tab.enabled` 可关）。
* 存储为 `config/chatprefix/prefixes.json` 与 `config/chatprefix/titles.json`。

## 与 Paper 版的差异

| 项 | Paper 26.3 | Forge 1.20.1 |
| --- | --- | --- |
| 存储格式 | prefixes.yml / titles.yml | prefixes.json / titles.json |
| 资源包着色器彩虹 | 支持（魔法色 + core/text 着色器） | 不支持，一律逐消息相位彩虹 |
| CraftEngine 图片前缀 | 支持 | 不支持 |
| 配置文件 | config.yml（Bukkit YAML） | chatprefix-common.toml（Forge config） |

Forge 1.20.1 的聊天渲染挂在 `ServerChatEvent` 上：Forge 在签名消息的 unsigned
decoration 里替换装饰结果，1.20.1 的聊天签名照旧有效，玩家消息内容不被重新解析。

## 指令

全部挂在 `chatprefix` 一条指令下（别名 `cp`），权限等级 2（op）管理、普通玩家可用 `titles` / `use`。

| 指令 | 作用 |
| --- | --- |
| `/cp set <玩家> [--rainbow] <文字>` | 设置前缀；加 `--rainbow` 就是彩虹前缀 |
| `/cp rainbow <玩家> on\|off` | 只开关彩虹，不改动前缀文字 |
| `/cp remove <玩家>` | 取消前缀 |
| `/cp get <玩家>` | 查看某位玩家当前的前缀与称号 |
| `/cp list` | 列出所有已设置的前缀 |
| `/cp title list\|grant\|revoke\|set\|info` | 称号池管理（titles.json） |
| `/cp titles` / `/cp use <称号\|none>` | 玩家查看与切换自己的称号 |
| `/cp preview <文字> [--rainbow]` | 预览一段前缀文字的渲染效果，不落库 |
| `/cp reload` | 重载配置、prefixes.json 与 titles.json |

## 安装

1. 把 `chatprefix-all-1.6.0-forge-1.20.1.jar` 放进服务端 `mods/` 目录。
2. 启动服务器，生成 `config/chatprefix-chatprefix-common.toml`（显示设置）与
   `config/chatprefix/prefixes.json`、`config/chatprefix/titles.json`。
3. `/cp set 玩家名 本服` 试试效果。

注意：本模组用计分板队伍实现 Tab/头顶前缀，与其它同样接管队伍前缀的模组
（LuckPerms-Forge 等的同类功能）互斥，用哪个就关另一个（`tab.enabled = false`）。

## 自己编译

```text
JDK 17+，gradle wrapper（Gradle 9.9.1，已含 gradlew）
./gradlew assemble
产物：build/libs/chatprefix-all-1.6.0-forge-1.20.1.jar
```

构建管线：ModDevGradle legacyforge 2.0.148（Forge 1.20.1-47.4.29）+ Shadow 9.6.1。
adventure 4.15（含 MiniMessage）shade 进 jar 并 relocate 到 `com.chatprefix.libs.kyori`，
成品经 SRG reobf（`reobfShadowJar`），可直接放进 Forge 1.20.1 服务器。

maven.neoforged.net 直连不通时，在 `gradle.properties` 里已有代理配置
（`systemProp.https.proxyHost=127.0.0.1`、端口 7890），按需调整或删除。
