<div align="center">

<img width="120" height="120" src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Legado"/>

# Legado / 阅读M

一个免费开源的 Android 阅读软件，支持自定义书源、订阅源与本地书籍。

[English](English.md) | 简体中文

[![Android](https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/syq17496152/legado/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

</div>

---

> **新用户？** 软件不提供内容，需要自行导入书源、订阅源或本地文件。可以先看看 [帮助文档](app/src/main/assets/web/help/md/appHelp.md)。

## 功能

1. 自定义书源，用 CSS、JSONPath、XPath、正则或 JavaScript 描述网页，抓取书名、目录和正文，规则在软件内有说明。
2. 书源规则同时支持搜索和发现，找书方式全部自定义。
3. 订阅源支持 RSS 和普通网页，列表并行解析，规则、图片和 HTTP 响应都有缓存。
4. 本地阅读支持 TXT、EPUB、MOBI、PDF、UMD、Markdown。
5. 书架有列表、网格和文件夹三种形态，支持标签与分组。
6. 阅读界面可调字体、字号、颜色、背景、行距、段距，支持简繁转换，内置多套主题。
7. 翻页支持覆盖、仿真、滑动、滚动等模式。
8. 替换净化可以去掉广告和无关内容；高亮规则按正则或字面量自动高亮，也能手动划线。
9. 支持系统 TTS 和自定义朗读引擎。
10. 内置竖屏视频播放器，支持多线路、多集和 WebView 降级播放，也支持漫画和图片阅读。
11. 自动任务用 cron 定时执行 JS 脚本，刷新目录、检查更新。
12. 开启 Web 服务后可以在浏览器里管理书架和书源，另外提供 MCP 工具接口。

软件开源、无广告，所有数据保存在本机。

## 下载

- [GitHub Releases](https://github.com/syq17496152/legado/releases)
- 测试包 `io.legado.miss.app.debug`：更新频繁，可与正式包共存
- 正式包 `io.legado.miss.app.release`：代码混淆压缩，同时提供 arm64-v8a 和 armeabi-v7a

需要 Android 6.0（API 23）及以上。

也可以从链接一键导入：

```
legado://import/{path}?src={url}
```

`path` 支持 `bookSource`、`rssSource`、`replaceRule`、`httpTTS`、`theme`、`readConfig`、`dictRule`、`addToBookshelf`。

## 构建

需要 JDK 17 和 Android SDK 36，Gradle 用项目自带的 Wrapper。

```bash
git clone https://github.com/syq17496152/legado.git
cd legado
build-legado.bat          # 测试包
build-legado.bat release  # 正式包
```

也可以直接用 Android Studio 打开运行。脚本里写死了本机的 JDK、SDK 和 Gradle 缓存路径，换机器时先改脚本头部。

单元测试：

```bash
ai_tests\venv\Scripts\python.exe ai_tests/scripts/run_unit_tests.py
```

`modules/web` 是 Web 管理前端，独立的 Vue 3 工程，用 `pnpm dev` 开发、`pnpm build` 构建。

## API

提供 Web 和 Content Provider 两种方式，常用接口见 [api.md](api.md)。完整路由在 `app/src/main/java/io/legado/app/web/api/routes/`。

## 文档

- [更新日志](app/src/main/assets/updateLog.md)
- [帮助文档](app/src/main/assets/web/help/md/appHelp.md)
- [书源规则教程](https://mgz0227.github.io/The-tutorial-of-Legado/)
- 开发规范与设计文档见 [docs/00-START.md](docs/00-START.md)

## 感谢

- [gedoor/legado](https://github.com/gedoor/legado)：本项目的源头。
- [Luoyacheng/legado-E](https://github.com/Luoyacheng/legado-E)：当前 fork 基线。
- [Rimchars/legado](https://github.com/Rimchars/legado)：Compose 化和 WebView 修复的参考。
- 以及 jsoup、Rhino、OkHttp、Room、Glide、Cronet 等开源项目。

## 免责声明

本项目只是一个阅读工具，不提供、不存储、不分发任何内容。内容均来自用户自行配置的来源，请自行判断合法性并遵守当地法律法规。

## License

GNU General Public License v3.0，详见 [LICENSE](LICENSE)。
