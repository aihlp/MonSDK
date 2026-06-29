# Recovery Gap Manifest (Phase 0)

_Generated 2026-06-29. Authoritative record of what was lost, what diverged, and the restoration strategy._

## Root cause (proven)

Codex's tested work lived in a working tree captured only as (a) verification screenshots and
(b) a UTF‑16 `git diff` backup at `backup/diabetes-status-20260628-182047/untracked-files.zip → working-tree.diff`.
The hand-off to git was the patch `git_command.txt`, which was a **partial subset** — it dropped the
entire AI inference runtime, the AI chat screen, and all localizations. Those were committed as
*artifacts without source* ("Last build" = 141 verification files; "Prod" = the patch subset).
HEAD is therefore "Prod minus the AI runtime and chat UI" — exactly the broken app observed on device.

## The two-branch model

Both descend from merge base **`6f5b2d5`**; neither is a superset of the other:

| Branch | Date | Contains (that the other lacks) |
|---|---|---|
| **Tested snapshot** (`working-tree.diff`) | Jun 28 | Full native AI runtime, chat UI, 18× `strings.xml`, ConfigAudit, grammar |
| **HEAD / "Prod"** | Jun 29 | Multi-flavor system (`program-flavors.json`, flavor manifests), unit-conversion engine (`UnitPreferenceStore`, `MetricUnitFormatter`, `ComputedMetricCalculator`), diabetes/mood programs, `AdaptiveTypography` |

Restoration is therefore a **3-way merge**: base `6f5b2d5`, *ours* = HEAD, *theirs* = tested snapshot.

## CLASS A — Pure loss (40 files): HEAD == base, all tested work missing → restore wholesale

Safe to take the tested version directly; HEAD has nothing there to preserve.

**AI inference runtime (the reason "AI doesn't start"):**
- `app/src/main/cpp/llama_jni.cpp` (+408), `app/src/main/cpp/CMakeLists.txt` (+25)
- `core/ai/AiEngine.kt` (+21), `core/ai/AiModels.kt` (+28), `core/ai/AiChatRepository.kt` (+62)
- `core/ai/AiAnalysisWorker.kt` (+47), `core/ai/AiResponseGrammar.kt` (+32), `core/ai/AiPromptConfig.kt` (+32)

**AI chat UI / settings:**
- `app/AiInsightsScreen.kt` (+409) — Scaffold + `windowInsetsPadding(ime.exclude(navBars))` keyboard fix, de-hardcoded goals, adaptive typography
- `app/SettingsSheet.kt` (+81)

**Core infra:** `core/config/ConfigAudit.kt`, `core/normalization/NormalizerService.kt`,
`core/storage/db/Daos.kt`, `core/domain/repository/EventRepository.kt`,
`core/storage/repository/EventRepositoryImpl.kt`

**Program + localization:** `program/bloodpressure/BloodPressureDefinitions.kt` (+45),
18× `res/values*/strings.xml`, `docs/creating-new-monitoring-app.md`, 5 test files.

> NOTE: 5 localization files (`values-hi/ja/ko/pt/tr`) are already PRESENT (HEAD matches tested).
> The leading hunk of each remaining `strings.xml` failed to reconstruct (base drift) — re-derive from the snapshot directly during restore.

## CLASS B — Diverged (16 files): 3-way merge required (68 conflict hunks total)

| File | Conflict hunks |
|---|---|
| `app/MainActivity.kt` | **32** (hotspot — both branches rewired heavily) |
| `app/HistoryScreen.kt` | 5 |
| `app/ui/MedViewModel.kt` | 5 |
| `core/domain/model/DomainModels.kt` | 5 |
| `core/ai/AiAnalysisUseCase.kt` | 4 |
| `core/ai/AiPromptBuilder.kt` | 3 |
| `core/ui/theme/ProgramTheme.kt` | 3 |
| `app/MedApplication.kt` | 2 |
| `app/di/ProgramModule.kt` | 2 |
| `core/ai/AiBackgroundAnalysisRunner.kt` | 2 |
| `core/config/ConfigRegistry.kt` | 2 |
| `app/StatisticsScreen.kt` | 1 |
| `core/domain/model/VisualConfig.kt` | 1 |
| `core/ui/components/PlatformWidgets.kt` | 1 |
| `AndroidManifest.xml` | 0 (auto-merges) |
| `core/analytics/AnalyticsEngine.kt` | 0 (auto-merges) |

## Prod-only files (keep as-is, ours): ~30

Multi-flavor + unit system + diabetes/mood programs — all post-snapshot work to preserve:
`app/build.gradle`, `app/program-flavors.json`, `app/src/{glucose,mood,bloodpressure}/**`,
`core/units/UnitPreferenceStore.kt`, `core/analytics/{AnalyticsUnitFormatter,MetricUnitPreferenceProvider}.kt`,
`core/domain/model/{ComputedMetricCalculator,MetricUnitFormatter}.kt`,
`core/ui/theme/{AdaptiveTypography,UiNormalizationContract}.kt`, `app/UiText.kt`,
`app/di/ProgramCatalog.kt`, `core/ai/AiAnalysisForegroundService.kt`,
`program/{diabetes,mood}/**`.

## Restoration strategy (Phase 2)

1. **Branch** off HEAD (`recovery/ai-runtime-restore`); never work on `main` directly.
2. **CLASS A**: write tested versions in dependency order — native engine → AI core → chat UI →
   localizations. Build (`assembleBloodpressureDebug`) after each group.
3. **CLASS B**: 3-way merge per file (base `6f5b2d5` / ours HEAD / theirs snapshot). Resolve the
   68 conflicts by intent: keep Prod's unit/flavor wiring AND the snapshot's AI wiring. MainActivity
   last (it depends on everything).
4. **Reconcile stashed session edits** (`stash@{0}`) only where they fill a genuine gap the snapshot
   doesn't cover (graph alpha/curvature/thickness); validate as new design.
5. **Verify** each milestone against the committed `verification/*.png` screenshots + on-device.

## Provenance / how to reproduce
- Tested diff: `backup/diabetes-status-20260628-182047/untracked-files.zip → working-tree.diff` (UTF‑16, base `6f5b2d5`)
- Decode: `iconv -f UTF-16 -t UTF-8`; reconstruct via `git archive 6f5b2d5 -- <files> | tar -x` then `git apply --reject`
- Classify: `git diff --quiet 6f5b2d5 HEAD -- <file>` (clean ⇒ CLASS A)
