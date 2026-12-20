# 阅读页背景素材：来源与复现（read-bg-refresh-20261210）

## 合规声明（R-10）

- 全部素材由仓库内 Python 脚本生成，**未使用任何生图模型**，无外网下载、无第三方版权素材。
- 生成过程确定性：每个预设固定随机种子；相同 Pillow/numpy 版本下可重复得到同一画面。
- 老图 8 张沿用仓库既有 `app/src/main/assets/bg/*.jpg`，本次**原样保留、未重压缩**。

## 复现命令

```bash
# 依赖：项目虚拟环境（Pillow 13.x + numpy 2.x）
ai_tests/venv/Scripts/python.exe tools/read-bg/generate_read_bg.py
ai_tests/venv/Scripts/python.exe tools/read-bg/build_preview_gallery.py --final

# 直接落库（覆盖 assets/bg 中同名文件）
ai_tests/venv/Scripts/python.exe tools/read-bg/generate_read_bg.py --out-dir app/src/main/assets/bg
```

> `generate_read_bg.py` 输出 1080×2400 JPEG，按质量档位自动降到 ≤250KB；`manifest.json` 记录每张的尺寸/质量/字节/亮度/对比度/sha256。

## 最终 16 张来源

| 名称 | 来源 | 说明 |
|---|---|---|
| 午后沙滩 / 宁静夜色 / 山水墨影 / 山水画 / 明媚倾城 / 深宫魅影 / 清新时光 / 边彩画布 | 仓库既有素材 | 用户认可，原样保留 |
| 护眼绿 | 脚本生成 | 鼠尾草绿纸纹 + 竹叶淡影 |
| 羊皮纸 | 脚本生成 | 唯一一张羊皮纸：做旧、折痕、斑驳、边缘磨损 |
| 磨砂白 | 脚本生成 | 柔光 + 云斑磨砂白 |
| 云夜 | 脚本生成 | 横向夜云层次（无星无月） |
| 深夜蓝 | 脚本生成 | 密集星空 + 斜向星云带 |
| 墨绿夜 | 脚本生成 | 左右竹竿 + 竹叶剪影 |
| 月夜 | 脚本生成 | 左上角小淡月 + 山峦剪影 |
| 夜雨 | 脚本生成 | 细雨 + 底部暖色街灯光斑 |

## 交付文件校验（SHA-256）

| 文件 | 字节 | SHA-256 |
|---|---|---|
| 护眼绿.jpg | 214659 | 6aae0db341904c4d0d82b188094ceb1423a94a634a62c59a745069352952cab3 |
| 羊皮纸.jpg | 238211 | 1d58759e57f79036265de35bc6d2bcc70d322be427872d46a22f368bffd4db85 |
| 磨砂白.jpg | 157349 | 5df8c946ec4dcc956cb874f32177619b5ccae173c0caeb5a19a7be663cd305b5 |
| 云夜.jpg | 143921 | 07c3095d144698bf886d3cd4566b14f193c9df57c8c0ddf202c0f1bda2fc8771 |
| 深夜蓝.jpg | 90634 | 3afe93149e30b6603c4d5379159393f268b37d5eca952ef28a01a8c7ac59edb7 |
| 墨绿夜.jpg | 89453 | 88a1526f5d1fa82985569538dd28681efa2297aba89cd355f6b16732086e7c9a |
| 月夜.jpg | 74839 | 9b9a59147816d42ab298db16bbc0b4c0cffb5f332c7dc357e346ccf7ffb7b87e |
| 夜雨.jpg | 176558 | a57255b4ec7916d31c3ff1f2414ef80f1298c086d343b21a69cc32ed56149694 |

## 删除清单（由别名兜底）

`护眼漫绿.jpg`、`新羊皮纸.jpg`、`羊皮纸1.jpg`、`羊皮纸2.jpg`、`羊皮纸3.jpg`、`羊皮纸4.jpg`
→ 运行时由 `PresetBackgrounds.resolve` 映射到 `护眼绿.jpg` / `羊皮纸.jpg`。
