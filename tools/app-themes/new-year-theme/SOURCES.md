# 新春纳福（R41.4 / R42）素材来源与可重放声明

## 来源

- **R42 起：底图 / 文件夹封面 / 4 栏图标来自用户提供的素材**（原始位置：用户桌面 `新春纳福/`，已随仓入库 `source/`）：
  - `source/background.png`：红金年节主底图（灯笼/梅枝/祥云/烟花/窗棂），1152×2048（用户原图同尺寸）。
  - `source/folder_cover.png`：金马红金描金框文件夹封面，1024×1024（用户原图 1226×1226 等比缩放）。
  - `source/icons/{xin,chun,fu,na}.png`：四个圆形徽章（新/春/福/纳），768×768（用户原图 1536×1536 等比缩放，白底）。
- **全部衍生素材由 `generate_assets.py` 确定性派生**（固定参数/无随机、不调用任何生图模型）：
  - 底图组：`source/background.png` → 日间提亮暖调 / 夜间深酒红压暗 + 暗角 → `background.jpg`；放大裁切 + 纵向渐变压层 → `book_info_background.jpg`；中心裁切强模糊 + 底色融合 → `panel_background.jpg`。
  - 文件夹封面：`source/folder_cover.png` → 日间原彩优化 / 夜间深酒红调色 → `folder_cover.jpg`。
  - 4 栏图标**矢量化**：源徽章按非白像素自动求圆裁切为透明底 → `vtracer`（color-cluster/stacked/spline，color_precision=5、layer_difference=24、path_precision=1）→ `assets/icons/svg/{bookshelf,discovery,rss,my}.svg` → `resvg_py` 渲染 144×144 `*_selected.png`；`*_normal.png` 由同一矢量 SVG 按亮度重映射为暖金/暗金低饱和色（日/夜两套）再渲染。
  - 封面合集 6 张：源底图/文件夹封面 6 组取景裁切 + 描金题字（`STXINGKA`/`STSONG` 系统字体，仅运行时绘制不入库字体）+ 朱印 + 暗角；夜间版本再做深酒红调色。题材：纳福/迎春/新岁/年丰/吉祥/团圆（无第三方 IP/Logo）。
- 题材均为传统年节吉祥纹样，无成人、恐怖向内容。

## 产物清单

| 类别 | 路径 | 规格 |
|------|------|------|
| 主题底图（日/夜） | `assets/theme/{day,night}/background.jpg` | 1080×1920 |
| 详情页背景 | `assets/theme/{day,night}/book_info_background.jpg` | 1080×1920，放大裁切 + 渐变压层 |
| 面板/卡片壁纸 | `assets/theme/{day,night}/panel_background.jpg` | 1080×1920，强模糊 + 底色融合 |
| 文件夹封面（日/夜） | `assets/folder_covers/{day,night}/folder_cover.jpg` | 512×512 |
| 底栏 4 栏图标矢量源 | `assets/icons/svg/{bookshelf,discovery,rss,my}.svg` | vtracer 矢量（含 viewBox） |
| 底栏 4 栏图标 PNG | `assets/icons/{day,night}/{key}_{normal,selected}.png` | 144×144 透明 PNG |
| 封面合集（日 6 张 + 夜 6 张） | `assets/covers/{day,night}/cover_1..6.jpg` | 360×480 竖版书封 |
| SHA-256 登记 | `assets/manifest.json` | 全部产物 |

## 重放命令

```bash
ai_tests\venv\Scripts\python.exe tools/app-themes/new-year-theme/generate_assets.py
ai_tests\venv\Scripts\python.exe tools/app-themes/new-year-theme/build_kit.py
```

> 依赖：`Pillow`、`numpy`、`vtracer`、`resvg-py`（已装入 `ai_tests/venv`；缺 `vtracer/resvg-py` 时图标回退栅格缩放并告警）。

## 合规

- 用户提供素材随仓入库（`source/`，共约 7.2MB；原图已等比优化压缩入库）；衍生图完全可由随仓脚本重放。
- 不调用生图模型；无第三方 IP / Logo / 原作文案；无成人、恐怖向内容。

## R43 更新（2026-12-17）

- 底图重构：画布由 1080×1920 改为 **1080×2400（9:20）**——源图 1152×2048 按宽等比缩放到 1080×1920 居中，上下各 240px 用「镜像 + 高斯模糊 + 距离渐变融合」无缝延展，保证 20:9 屏两侧灯笼/梅花/烟花装饰完整显示、16:9 屏恰好显示原画主体。
- 日间底图提亮：暖米白 `#FFF3E0` screen 混合 + gamma 提升 + 降低暗角/底部压暗，日间平均亮度 **0.380 → 0.593**（实测 `[STAT]` 输出；脚本断言 0.55~0.68）；夜间同步新画布重生成。
- 新增配套顶栏：`specs/top_bar_{day,night}.json`（名称「新春纳福顶栏」，regular 胶囊；日 `#FBEFE2`/88% + 朱红 `#C62828` 选中；夜 `#2B1414`/90% + 鎏金 `#D4A017` 选中；cornerScale 1.1）；`build_kit.py` v3 打包 `top_bar_{day,night}.zip`，套件共 **10 组件**。

## R45 更新（2026-12-18）

- **12 生肖文件夹封面全套**：用户提供 `E:\Users\shiyq\Desktop\新春纳福\12生肖文件夹封面全套\{鼠..猪}.png`（12 张 1536×1536 PNG）；一次性等比缩放优化入库 `source/folder_covers/`（768×768 PNG optimize，约 10.2MB）：
  - `01_shu.png`(鼠) `02_niu.png`(牛) `03_hu.png`(虎) `04_tu.png`(兔) `05_long.png`(龙) `06_she.png`(蛇) `07_ma.png`(马) `08_yang.png`(羊) `09_hou.png`(猴) `10_ji.png`(鸡) `11_gou.png`(狗) `12_zhu.png`(猪)
- `generate_assets.py`（manifest version=4，62 文件）：按固定 `ZODIAC_ORDER` 顺序派生 `assets/folder_covers/{day,night}/folder_cover_01..12.jpg`（512×512 JPEG q92 optimize）：日间 `Color 1.05` + `Contrast 1.03` + `UnsharpMask(1.2,60,2)`；夜间沿用金马夜间调色（去饱和乘子 `[0.74,0.52,0.48]` + 高光保留 + 深酒红底 `#1A0E0E` 12% 混合 + 0.88 乘子 + vignette 0.30）。旧单图 `folder_cover.jpg` 产物已移除（源 `source/folder_cover.png` 保留，继续用于封面合集取景）。
- `build_kit.py`（`KIT_VERSION=4`）：`folder_cover_{day,night}.zip` 打包含 12 张图（`images/folder_cover_01..12.jpg`）+ `folder_cover.json`（`images` 有序 12 项、`mode="sequence"`、`labels` 12 生肖、`image` 兼容首图）；`appearance_kit.json` 绑定 `dayFolderCover/nightFolderCover=新包`。

## R46 更新（2026-12-18 · 细节精修 v5）

- **底栏图标 normal 态重映射**：`NORMAL_RAMP_DAY` 改暖铜金（`#5E2214 → #8E3F1F → #BE6A26 → #E0A33C → #F7D98E`），`NORMAL_RAMP_NIGHT` 改高对比暖金（`#8A3A22 → #B85E2A → #DC9238 → #F3BC5E → #FFE5AC`）；解决旧浅米/灰褐渐变在胶囊上偏灰、四栏字形难辨问题；`selected` 保持原彩红金徽章不变。
- **悬浮玻璃胶囊边界**：`build_kit.py` `navigation_zip` 写入 `borderColor`/`borderAlpha`/`opacity`——日间金 `#D4A017` 55%、夜间香槟金 `#E8B85C` 45%，opacity 72→64（日）/68（夜）增强玻璃通透；渲染链路既有 `NavigationBarIconConfig.Config.borderColor/borderAlpha` + `MainActivity`/Compose 底栏描边直接消费，无需改渲染代码。
- **右上题字提亮**：`generate_assets.py` 新增 `_enhance_brand_text`（区域 `805..925 × 295..355`，按区域中位亮度提取金色笔画并定向提亮 + 柔和描边/夜光；不改字形、不重排文字），`build_theme_images` 对日/夜最终画布调用。
- **文字层次**：`specs/theme_day.json` `uiFontColor` `#3B1E1A → #2A120E`（我的页/文件夹标签等二级文字=uiFontColor@72%，更深暖棕提对比）；`specs/theme_night.json` `#FFF1E6 → #FFF8F2`。
- **夜间生肖封面**：`_grade_folder_cover` 夜间乘子 `[0.74,0.52,0.48] → [0.86,0.66,0.50]`、高光保留 0.16→0.26（阈值 0.55）、整体乘子 0.80→0.88、深酒红混合 0.12→0.10、vignette 0.30→0.26，保留红金喜庆饱和度（金马不再偏铜）。
- 套件版本 `KIT_VERSION=5`、`AppearanceKitManager.NEW_YEAR_KIT_VERSION="5"`（存量 v4 自动重导入升级）；`new_year_nanfu_kit.zip` 重建（4,073,647B）。

## R47 更新（2026-12-18 · 文件夹封面套件绑定 v6）

- **12 生肖升公共只读内置合集**：`build_kit.py` 的 `KIT_VERSION=6`，`folder_cover_{day,night}.zip` 的 `folder_cover.json` 写 `dirName="builtin_zodiac"`、`name="十二生肖"`、`builtin=true`；`appearance_kit.json` 的 `binding.dayFolderCover/nightFolderCover` 引用同上（`dirName=builtin_zodiac`、`name=十二生肖`）。
- 导入时 `FolderCoverManager.importZip(..., allowBuiltin=true)` 命中 `builtin=true` 会按固定目录 `builtin_zodiac` 覆盖式重建只读合集（所有启用了该合集的套件共用同一份，不再为新春套件单独复制普通目录）。
- 素材本身（12 张 512×512 JPEG 日/夜 + `labels` 12 生肖 + `mode="sequence"`）与 R45/R46 完全一致，未改动 `generate_assets.py`。
- `AppearanceKitManager.NEW_YEAR_KIT_VERSION="6"`：存量套件升级分支先迁移旧全局新春文件夹封面偏好（目录 `new_year_folder_cover_*`）到新春套件配置并清理旧目录；`new_year_nanfu_kit.zip` 重建（4,073,653B）。
