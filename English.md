<div align="center">

<img width="120" height="120" src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Legado"/>

# Legado / ReadM

A free and open-source Android reader with user-defined book sources and feeds.

English | [简体中文](README.md)

[![Android](https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/syq17496152/legado/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

</div>

---

> **New here?** The app ships no content. Import book sources, RSS sources or local files to get started. See the [help document](app/src/main/assets/web/help/md/appHelp.md).

## Features

1. Custom book sources. Describe a website with CSS, JSONPath, XPath, regex or JavaScript to fetch titles, chapters and content. The in-app guide covers the rule syntax.
2. Book source rules also power search and discovery.
3. RSS and web feed subscriptions, with parallel parsing and caching for rules, images and HTTP responses.
4. Local reading for TXT, EPUB, MOBI, PDF, UMD and Markdown.
5. Bookshelf with list, grid and folder layouts, plus tags and groups.
6. Customizable reading screen: font, size, colors, background, line and paragraph spacing, simplified/traditional Chinese, multiple built-in themes.
7. Page turning modes: cover, simulation, slide and scroll.
8. Replacement rules remove ads and clutter. Highlight rules match by regex or literal text, with manual annotations.
9. System TTS and custom speech engines.
10. Built-in immersive video player with multiple routes, episodes and WebView fallback; manga and image reading.
11. Auto tasks run JS scripts on a cron schedule to refresh chapters and check for updates.
12. Optional web service for managing the bookshelf and sources from a browser, plus an MCP tool interface.

The app is open source, ad-free, and keeps all data on the device.

## Download

- [GitHub Releases](https://github.com/syq17496152/legado/releases)
- Debug `io.legado.miss.app.debug`: frequent updates, installs alongside the release build
- Release `io.legado.miss.app.release`: minified, built for arm64-v8a and armeabi-v7a

Requires Android 6.0 (API 23) or higher.

Import from a link:

```
legado://import/{path}?src={url}
```

`path` can be `bookSource`, `rssSource`, `replaceRule`, `httpTTS`, `theme`, `readConfig`, `dictRule` or `addToBookshelf`.

## Build

JDK 17 and Android SDK 36 are required. Gradle comes from the project wrapper.

```bash
git clone https://github.com/syq17496152/legado.git
cd legado
build-legado.bat          # debug
build-legado.bat release  # release
```

You can also open the project in Android Studio and run it. The script hard-codes local JDK, SDK and Gradle cache paths, so adjust the header on another machine.

Unit tests:

```bash
ai_tests\venv\Scripts\python.exe ai_tests/scripts/run_unit_tests.py
```

`modules/web` is the web admin frontend, a standalone Vue 3 project. Use `pnpm dev` and `pnpm build`.

## API

Web and Content Provider APIs are available. Common endpoints are documented in [api.md](api.md); the full route list lives in `app/src/main/java/io/legado/app/web/api/routes/`.

## Documentation

- [Changelog](app/src/main/assets/updateLog.md)
- [Help](app/src/main/assets/web/help/md/appHelp.md)
- [Book source tutorial](https://mgz0227.github.io/The-tutorial-of-Legado/)
- Development rules and design docs: [docs/00-START.md](docs/00-START.md)

## Credits

- [gedoor/legado](https://github.com/gedoor/legado): the original project.
- [Luoyacheng/legado-E](https://github.com/Luoyacheng/legado-E): the current fork baseline.
- [Rimchars/legado](https://github.com/Rimchars/legado): reference for Compose migration and WebView fixes.
- jsoup, Rhino, OkHttp, Room, Glide, Cronet and other open-source projects.

## Disclaimer

This is a reading tool only. It does not provide, store or distribute any content. All content comes from sources configured by the user; please comply with local laws and the terms of the sources you use.

## License

GNU General Public License v3.0. See [LICENSE](LICENSE).
