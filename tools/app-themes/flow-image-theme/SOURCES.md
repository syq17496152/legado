# 流光幻境 素材来源与可重放声明

## 唯一底图

- `app/src/main/assets/theme_bg/dark_purple_bg.png`（本仓自研渐变底图，用户提供/认可）。
- 主背景 `background.png`：**逐字节复制**该底图（SHA-256 见 `assets/manifest.json`）。

## 派生素材

以下图片均由 `generate_assets.py` 从上述底图确定性派生（Pillow，禁生图模型）：

| 文件 | 派生方式 |
|------|----------|
| `day/book_info_background.png` | 放大 1.18 中心裁切 + 深色 0.42 压层 + 竖向深色渐变(0.24→0.56)（沉浸式 hero 标题固定白字，需中深底） |
| `day/panel_background.png` | 放大 1.06 + 高斯模糊 10 + 白色 0.46 压层 |
| `night/book_info_background.png` | 放大 1.18 中心裁切 + 深色 0.56 压层 + 竖向深色渐变(0.34→0.58) |
| `night/panel_background.png` | 放大 1.06 + 高斯模糊 10 + 深色 0.60 压层 |

- 所有派生均为**等比**缩放/裁切，无非等比拉伸。
- SHA-256 与尺寸登记在 [assets/manifest.json](./assets/manifest.json)。
- 重放命令：

```bash
ai_tests\venv\Scripts\python.exe tools/app-themes/flow-image-theme/generate_assets.py
ai_tests\venv\Scripts\python.exe tools/app-themes/flow-image-theme/build_kit.py
```

## 合规

- 无第三方 IP / Logo / 原作文案；无成人、恐怖向内容。
- 不调用任何生图模型；产物完全可由随仓脚本重放。

## R43 更新（2026-12-17）

- 新增配套顶栏：`specs/top_bar_{day,night}.json`（名称「流光幻境顶栏」，regular 胶囊；日浅紫玻璃 `#EAE2F5`/86% + 珊瑚 `#F0656D` 选中；夜深紫蓝 `#2A3056`/88% + 珊瑚 `#FF8A80` 选中；cornerScale 1.1）；`build_kit.py` v3 打包 `top_bar_{day,night}.zip`，套件共 **4 组件**。
- 主底图保持与 `app/src/main/assets/theme_bg/dark_purple_bg.png` 逐字节一致（抽象渐变底图中心裁切安全，不做延展）。
