# 发布链路（唯一权威，AD-08 / D-01）

> 本文件是**唯一**的发布口径说明。任何与本文件冲突的脚本头注释/旧文档一律以本文件为准。

## 现行链路（2026-11-22 起）

```
build-legado.bat            # 唯一出包入口（test/release 双包 → output/apk/{test,release}）
      ↓
publish_gitee_release.py    # 私仓先行：tag + Gitee Release + APK 上传
      ↓
output/private-release-{ver}.json   # 发布清单（含 APK sha256）
      ↓
promote_to_github.py        # 复用同一 APK（sha256 校验）→ publish_release.py --skip-build → 公仓快照
      ↓
publish_public_snapshot.py  # 生成过滤快照（排除 ai_tests/ docs/ .trae/ temp/ output/ …）
```

- **一键入口**：`publish.bat`（已指向 `publish_gitee_release.py`）；`publish.bat --dry-run` 预演。
- **构建口径**：交付/发布 APK 一律走 `build-legado.bat`（内置产物拷贝、Cronet 双门禁、daemon 编排）；禁止手动 `gradlew assembleXxx` 产出交付包。
- **双仓约束**：`master` 基线必须是本地 master（上游 `gitee/master`）；公仓 `origin/master` 是过滤快照，禁止作基线、禁止 `git pull origin master`（G-55）。
- **推送**：`pre-push` 默认拒绝一切推送；必须 `ALLOW_PUSH=1` 且通过敏感资产扫描。

## 已废止（历史裁定，仅留档）

| 旧口径 | 原位置 | 废止日期 | 说明 |
|---|---|---|---|
| 「平台口径仅 GitHub，Gitee 发布层已清理」 | `scripts/publish_release.py` 头部 | 2026-11-22 | 与 2026-11-12 私仓先行裁定冲突；保留脚本但仅作 `--skip-build` 下游使用 |
| `publish.bat` 直调 `publish_release.py` | `publish.bat` | 2026-11-22 | 已改为 `publish_gitee_release.py` |

## 校验

- `scripts/version_code_policy.py` 与 `app/build.gradle` 的 versionCode 公式必须一致（后续由门禁断言，见 tasks 5.2）。
- 发布前门禁：`run_gates.py --stage publish --test-apk <path> --release-apk <path>`（参数缺失将 FAIL，不再 SKIP）。
