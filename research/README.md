# research/ · 长期研究资产根

> 目录语义：**长期研究素材**（竞品克隆、逆向分析证据、专题调研素材）。与 `temp/`（一次性草稿，可整删）严格区分。
> 建立：2026-11-22（自 `temp/` 提升，见 [仓库顶层拓扑治理](../docs/specs/repo-topology-governance-20261122/README.md)）

## 内容

| 子目录 | 内容 | 来源 | 可删除性 |
|---|---|---|---|
| `forks-comparison/` | 竞品仓库本地克隆（65 个），用于行级对比与移植参考 | 原 `temp/forks-comparison` | **不可删**；克隆地址与 HEAD 记录在 `docs/project-rules/forks-comparison.md`，删除后可按账本恢复 |

## 约束

- 本目录**不入库**（`.gitignore` 为 `/research/*`，仅本 README 例外）。
- 新增子目录须在 [仓库顶层拓扑治理](../docs/specs/repo-topology-governance-20261122/spec.md) 的 R6 分类清单登记。
- 真实源数据、token、cookie 等敏感内容**禁止**放入本目录。
