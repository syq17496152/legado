# 磨砂玻璃晨昏套件 素材来源与可重放声明

## 源底图（本仓既有自研资产）

- `source/morning_background.jpg`：R41 从原入库 `frosted_dawn_dusk_kit.zip` 的 `theme_day.zip/background.jpg` 原样提取。
- `source/night_background.jpg`：同上，取自 `theme_night.zip/background.jpg`。

## 派生素材（`generate_assets.py` 确定性生成，禁生图模型）

| 文件 | 派生方式 |
|------|----------|
| `day/background.jpg` / `night/background.jpg` | 逐字节复制源底图（主背景） |
| `day/book_info_background.jpg` | 等比放大 1.18 中心裁切 + 深色 0.42 压层 + 竖向渐变 0.24→0.56（沉浸式 hero 白字可读） |
| `day/panel_background.jpg` | 等比放大 1.06 + 高斯模糊 10 + 白色 0.46 压层 |
| `night/book_info_background.jpg` | 等比放大 1.18 中心裁切 + 深色 0.56 压层 + 竖向渐变 0.34→0.58 |
| `night/panel_background.jpg` | 等比放大 1.06 + 高斯模糊 10 + 深色 0.60 压层 |

- 全部派生为**等比**缩放/裁切，无非等比拉伸；SHA-256 见 `assets/manifest.json`。
- 顶栏配置 `specs/top_bar_{day,night}.json`：沿用既有入库顶栏配置（晨雨顶栏 / 夜雨顶栏）。
- 配色/字体色/底图字段见 `specs/theme_{day,night}.json`（统一 6 位 `#RRGGBB`）。

重放命令：

```bash
ai_tests\venv\Scripts\python.exe tools/app-themes/frosted-dawn-dusk-theme/generate_assets.py
ai_tests\venv\Scripts\python.exe tools/app-themes/frosted-dawn-dusk-theme/build_kit.py
```

## 合规

- 无第三方 IP / Logo / 原作文案；无成人、恐怖向内容。
- 不调用任何生图模型；产物完全可由随仓脚本重放。

## R43 更新（2026-12-17）

- 底图延展：源图 1080×1440（3:4）按宽等比缩放后置于 **1080×2400（9:20）** 画布中央，上下各 480px 镜像 + 高斯模糊（半径 24）+ 距离渐变融合延展（雾面观感无缝），解决 16:9/20:9 屏 `CENTER_CROP` 只显示约 75%/60% 宽度的问题。
- `assets/{day,night}/background.jpg` 由脚本派生（q90 JPEG，尺寸断言 1080×2400），`assets/manifest.json` 增加 `canvas` 字段与 `version=3`；`build_kit.py` v3 校验改为「与派生资产一致 + 尺寸 1080×2400」。
- 顶栏（晨雨顶栏 / 夜雨顶栏）为既有配套设计，R43 保留不变。
