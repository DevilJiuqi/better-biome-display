# 更好的自定义群系显示（Better Biome Display）

灵感源自《黑暗之魂》系列的切换区域设计：自定义群系/维度信息的文字显示，以及自定义音效和背景效果的 HUD 模组。
支持 Fabric / Forge / NeoForge 多个版本，并额外提供带「领域系统」的领域版。

**源码仓库**：[DevilJiuqi/better-biome-display](https://github.com/DevilJiuqi/better-biome-display)

> **非官方声明**：本模组为非官方同人作品，与 Mojang Studios、FromSoftware、Bandai Namco 均无任何关联。
> 文中的名称仅用于说明灵感来源。

> **AI 辅助开发声明**：本项目在开发过程中使用了 AI 编程助手辅助编写代码、文档与测试用例；
> 所有需求设计、功能取舍、游戏内实测与发布均由作者（DevilJiuqi）负责。

## 功能特性

- **字体 HUD**：自定义 TTF/OTF 字体、字号、清晰度、描边、阴影、位置、三阶段动画、显示延迟/冷却、常驻显示、预览动画
- **背景 HUD**：PNG 背景图，淡入/淡出/位移/缩放动画、常驻显示、预览动画；超过 2048 像素的图片加载时会自动等比缩小
- **音效**：OGG 音效、播放冷却、单通道播放（新音效直接打断旧音效）
- **预设系统**：保存 / 加载 / 覆盖 / 重命名预设，支持 ZIP 导入导出
  （内置路径穿越、解压条目数/体积上限、单文件大小与结构校验、每类文件数量上限等防护）
- **本地资源上限可调**：`config/better-biome-display/client-limits.json`
  - `maxLocalFileMb`（字体/音效，默认 20）
  - `maxLocalImageMb`（图片大小，默认 10）、`maxLocalImagePixels`（图片像素，默认 16777216 = 4096×4096）
  - 修改后自动热失效刷新，无需重启
- **领域版额外功能**：
  - 领域系统：用「领域魔杖」框选区域创建/修改领域，用「领域管理之书」管理领域；支持多个不相连矩形组成的形状；进入领域时显示领域名、领域背景与领域音效
  - 多人同步：领域数据按需拉取/下发，自定义资源分块上传、按需下载
  - 权限与编辑锁：`/domain share`、`/domain unshare`、`/domain shares`、`/domain transfer`；同一领域同一时间只允许一名玩家编辑形状
  - 限制模式：`/domain restrict on|off|reload|status|help`；服主通过 `server_lib` 提供资源库（所有人可见），玩家上传被禁用
  - 上传配额：默认每人总量 50MB / 24 个文件（字体 30MB / 4 个，背景 10MB / 10 个，音效 10MB / 10 个），单文件最大 20MB（硬上限），可在 `server-config.json` 调整
  - 领域预设：与全局预设同目录、双向通用
  - 资源安全校验：字体 / OGG 解码前做结构预检，PNG 有文件大小与像素上限防护，服务端拒绝客户端上传非资源类型文件

## 支持的版本与文件

| 加载器 | Minecraft | 文件 | 说明 |
|---|---|---|---|
| Fabric | 1.20.1 | `better-biome-display-fabric-1.20.1-1.0.0.jar` | 需 Fabric API |
| Fabric | 1.21.1 | `better-biome-display-fabric-1.21.1-1.0.0.jar` | 需 Fabric API |
| Fabric | 1.21.11 | `better-biome-display-fabric-1.21.11-1.0.0.jar` | 需 Fabric API |
| Fabric | 1.21.11 | `better-biome-display-fabric-1.21.11-domain-1.0.0.jar` | 领域版，需 Fabric API |
| Forge | 1.20.1 | `better-biome-display-forge-1.20.1-1.0.0.jar` | |
| NeoForge | 1.21.1 | `better-biome-display-neoforge-1.21.1-1.0.0.jar` | |
| NeoForge | 1.21.11 | `better-biome-display-neoforge-1.21.11-1.0.0.jar` | |

> ⚠️ Fabric 1.21.11 的「普通版」和「领域版」不能同时安装（二选一）。

## 安装

1. 安装对应的加载器（Fabric 版本需要同时安装 Fabric API）
2. 将对应 jar 放入游戏目录的 `mods` 文件夹（服务器则放入服务端 `mods`）
3. 启动游戏，在模组设置界面中配置（具体快捷键见游戏按键设置）

## 自定义资源位置

- 字体：`config/better-biome-display/fonts/*.ttf`、`*.otf`
- 背景：`config/better-biome-display/backgrounds/*.png`
- 音效：`config/better-biome-display/sounds/*.ogg`
- 资源库（领域版限制模式，服主放置）：`config/better-biome-display/server_lib/{fonts,backgrounds,sounds}/`
- 客户端本地上限：`config/better-biome-display/client-limits.json`
- 服务端配置（限制模式/上传配额）：`config/better-biome-display/server-config.json`

## 已知限制

- 领域版的专用服务器字体贴图渲染目前只内置了 Windows natives（LWJGL）；Linux / macOS 专用服务器会跳过服务端绘字（不会崩溃）；单机 / 局域网不受影响
- 背景图超过 2048 像素会自动缩小到最大边 2048 后显示
- 自定义字体 / 背景 / 音效需自行准备，本模组不包含任何游戏原版素材

## 用户须知 / 免责声明

- 本模组为非官方同人作品，与 Mojang Studios、微软、FromSoftware、Bandai Namco 均无任何关联；文中提到的名称仅用于说明灵感来源。
- 本模组按“现状（AS IS）”提供，不提供任何明示或暗示的担保；在适用法律允许的最大范围内，作者不对因使用或无法使用本模组导致的存档损坏、数据丢失、游戏崩溃或其他损失承担责任。建议使用前备份存档。
- 本模组支持导入玩家自定义的字体、背景图片、音效及预设压缩包（ZIP）。这些第三方文件由玩家自行提供与选择，其版权与内容合法性由导入者自行负责；请只导入你拥有权利或已获得授权、来源可信的文件。
- 模组只会把导入的文件当作字体 / 图片 / 音频读取，不会执行其中的代码；程序会校验文件大小与格式结构，但无法保证第三方文件完全无害。
- 多人游戏的领域模式下，服务器会保存玩家上传的资源并在玩家之间同步；服主与玩家应自行了解并管理服务器中的上传内容。
- 请从本仓库的 Releases（发布页）下载本模组，谨防来源不明的二次打包版本。
- 完整授权条款见 [LICENSE](LICENSE)（PolyForm Noncommercial License 1.0.0）；如不同意以上条款，请勿安装或使用本模组。

## 授权 / License

本项目采用 **PolyForm Noncommercial License 1.0.0**（源码公开 · 免费非商业使用）。完整条款见 [LICENSE](LICENSE)。

## 第三方组件声明

领域版 jar 内的 `bbd-libs/` 目录打包了 **LWJGL 3.3.3**（含 lwjgl-stb 及 Windows natives），用于专用服务器端字体贴图光栅化，遵循 **BSD 3-Clause** 许可。完整声明与许可证文本见 [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt)。

## 灵感来源 / 致谢

- 灵感来源：《黑暗之魂》系列的切换区域设计
- 感谢测试与反馈的朋友们，以及 Fabric / Forge / NeoForge / Gradle 等开源工具链

## 隐私说明

本模组不进行任何外部网络请求、不收集任何数据。仅在多人游戏的领域模式下，由服务器保存玩家上传的自定义资源并在玩家间同步使用。

## 开发构建（可选）

- 根工程（Fabric 1.20.1 / 1.21.1 / 1.21.11 / 领域版）：
  `gradlew.bat --offline :fabric-1.20.1:build :fabric-1.21.1:build :fabric-1.21.11:build :fabric-1.21.11-domain:build`
- Forge 1.20.1：在 `forge-1.20.1` 目录执行 `gradlew.bat --init-script ../_forge_mirror_init.gradle build`
- NeoForge 1.21.1 / 1.21.11：在各自目录执行 `gradlew.bat --init-script ../_mirror_init.gradle build`
- 产物位于各模块 `build/libs/`
