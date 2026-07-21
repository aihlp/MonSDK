# Creating A New Monitoring App

This guide describes the normal edit surface for adding a new flavor to MonSDK. MonSDK ships
several monitoring apps from one module via Android product flavors: `app/program-flavors.json`
declares the flavor, `app/src/<flavor>/` holds its per-flavor resources and manifest override, and
`ProgramCatalog.kt` registers its program module. There is no per-app fork/rename step -- every
flavor lives in this project side by side.

## 1. Register The Flavor

Edit:
- `app/program-flavors.json`: add an entry (`name`, `applicationId`, `program` id, `appName`,
  `versionCode`, `versionName`).
- `app/src/<flavor>/res/values/strings.xml`: `app_name` (create the flavor's `res/values` dir if new).
- `app/src/<flavor>/AndroidManifest.xml`: only needed once you've defined the program's Health
  Connect mappings in step 7 -- see that section.

Keep Kotlin package renames as a separate mechanical change. Do it once, after tests pass with the new program config.

## 2. Change Branding

Edit:
- launcher icons in `app/src/<flavor>/res/mipmap-*` and `drawable`.
- `ProgramVisualConfig` in the active program definition.
- store/privacy copy outside the template source tree.

Do not hardcode colors directly in shared screens. Put reusable theme values in program visual config.

The template UI is normalized for a family of independent apps. Derived apps may change product identity, program content, localized copy, launcher art, metric definitions, graph series, semantic palettes, and integration mappings. They must keep the shared Material 3 interaction model identical:

- `useDynamicColor = false`; app colors come from program config, not the user's device wallpaper.
- 4dp spacing grid, 16dp screen horizontal padding, and at least 80dp bottom content padding.
- 48dp minimum touch targets for app-bar actions, tabs, steppers, buttons, and icon controls.
- 32dp minimum chip height.
- shared typography tokens from `UiNormalizationContract`.
- no program-specific branches inside shared screens.

`ConfigAudit.validate()` enforces these invariants. A new monitoring app should fail tests before review if its base UI diverges from the template.

## 3. Define The Program

Use `app/src/main/java/com/medmonitoring/program/bloodpressure` as the reference. For a new vertical, create a sibling package such as:

```text
app/src/main/java/com/medmonitoring/program/glucose
```

Define:
- `UniversalProgramDefinition`
- `ProgramUiDefinition`
- `ProgramAnalyticsSchema`
- `ProgramRecordMapper`

Then register the new module in `ProgramCatalog.all` in
`app/src/main/java/com/medmonitoring/app/di/ProgramCatalog.kt`.

## 4. Add Metrics And Input Fields

Declare metrics in `metricComponents`, `recordSchema`, and `recordScreenBlocks`.

Use existing `WidgetType` renderers when possible. If a new widget is genuinely required:
- add the renderer to common UI;
- register it in `ConfigRegistry`;
- add or update the raw-event mapper;
- add a config audit test.

Core record/history/statistics screens should not check for a specific program id.

## 5. Add Analytics Rules

Add analytics metrics, tag groups, actions, and rules to the program analytics schema.

Rules must match renderer support in `ConfigRegistry.analyticsRuleRenderers`. Tests should validate the generic contract and place vertical-specific expected behavior in reference-program tests.

Do not infer adherence from the presence of `taken` / `missed` statuses. An action can represent medication, insulin, food, procedures, symptoms, or arbitrary events. The analytics core may calculate adherence only when the action declares an `ActionAdherenceConfig` with a schedule model such as daily, interval-days, or hourly. Without that model, statuses are just event context and can be used for comparisons, but not for percent adherence.

Treat record tags as BI dimensions. A program's `TagGroupConfig` must declare semantic role through `DimensionRole`: helpful, harmful, symptom, medication, context, custom, system, or data-quality. The analytics engine must use this schema role for severity and grouping decisions; it must not hardcode meaning from ids such as `healthy` or `unhealthy`. Program content owns the domain vocabulary, core analytics owns the statistical rules.

The analytics pipeline must work without AI:
- records provide canonical measurements, events, and dimensions;
- `AnalyticsEngine` produces dashboard metrics, data summary, and findings;
- UI findings render directly from `AnalyticsState`;
- AI prompt builders consume `AnalyticsState` as prepared context and must not be the only place where insights exist.

## 6. Add Graphs And Statistics

Update `graphDefinition`:
- metrics listed in `metrics`;
- `series` that reference declared metrics;
- safe zones and empty state text;
- graph labels with localization keys.

Run config tests after every graph change.

## 7. Configure Health Connect And Sensors

Edit `integrations` in the program definition.

Health Connect mappings are optional and program scoped. Only request Android permissions in `AndroidManifest.xml` for the vertical being shipped.

Keep storage units aligned with Health Connect canonical getters used by `HealthConnectMapper`. For example, glucose is stored as mmol/L from `BloodGlucoseRecord.level.inMillimolesPerLiter`; mg/dL is an input/display mode on the wheel, not a separate stored metric or per-program converter.

Use the same mapping roles across verticals:
- the app's key clinical parameter is `HealthConnectMappingRole.PRIMARY_METRIC`;
- secondary signals such as steps, exercise, sleep, and weight are `HealthConnectMappingRole.CONTEXT_TAG`;
- context mappings should usually have empty `metricMappings` and `SensorRule` entries that transform values into context tags.

For a glucose app, the normal pattern is:
- `BLOOD_GLUCOSE` maps `"level"` to the canonical `glucose` metric;
- if weight is a product-level key parameter, `WEIGHT` maps `"weight"` to the canonical `weight` metric in kg;
- steps, exercise, and sleep are copied from the blood-pressure context pattern and adjusted only by rules/tags when clinically needed;
- meal timing such as fasting, before meal, after meal, bedtime, and random check is a normal tag group, not a separate metric.

When a parameter is clinically meaningful only with another parameter, keep the changing value in the record and keep stable source values in profile/configured input state. For example, weight alone is not enough for body composition context: store each record's `weight` in kg, store stable user `height` in cm as a profile metric, and declare `bmi` as a computed metric from `weight + height`. The wheel/input block owns display units such as kg, lb, stone, cm, and inch; storage remains canonical. Do not expect height to arrive from Health Connect.

Do not mix unrelated value scales on one primary chart unless the shared graph renderer explicitly supports separate axes or normalization. A glucose app should keep the primary glucose graph readable and expose weight/BMI in metrics, history, AI, or a dedicated chart rather than flattening glucose against an 80 kg range.

Tag groups should stay reusable unless the vertical genuinely needs a new input type. The baseline manual context groups are:
- healthy / useful factors;
- unhealthy / harmful factors;
- symptoms;
- other medications;
- custom tags;
- vertical-specific context groups such as glucose meal context.

## 8. Configure AI Wording And Runtime

Edit prompt context through program config and localized strings. Keep AI storage, chat, checklist, and worker infrastructure in core.

The current template bundles the Android `llama.cpp` adapter and builds an arm64-v8a native runtime. Local AI is still optional at runtime: products may keep it disabled, ship a curated model registry, or remove the native runtime intentionally if they do not want local generation.

When keeping local AI:
- keep model download integrity checks enabled;
- keep prompts compact enough for phone inference;
- verify grammar-constrained JSON output;
- run a device smoke test where AI finishes with either a valid result or safe `Unavailable`.

## 9. Update Localization

Every key used by the program must be listed in `ProgramLocalizationConfig.translatableStringKeys` and exist in the base language resource.

Translate only the target locales for the product. Remove locales the product will not maintain.

## 10. Run Tests

Run:

```powershell
.\gradlew.bat test
.\gradlew.bat assembleDebug
```

Expected template integration time is one working day or less when the new app only supplies config, localization, branding assets, and program-specific analytics rules. If shared UI, storage, or renderer registry changes are required, treat that as template evolution first and update the audit/tests before shipping a derived app.

For device validation:

```powershell
.\gradlew.bat installDebug
```

Run `connectedDebugAndroidTest` only on a dedicated emulator or test device. That Gradle task may uninstall/clear the target app as part of the test APK lifecycle and must not be used on a device containing user data.

## 11. Configure Permissions Per Vertical

`app/src/main/AndroidManifest.xml` is the blood-pressure reference manifest and is shared by every
flavor -- do not edit it for a single vertical's needs, and do not assume a new flavor inheriting
it unchanged is correct. Instead, add `app/src/<flavor>/AndroidManifest.xml` that adds whatever
permissions this program's `healthConnectMappings` need beyond the base set, and removes
(`tools:node="remove"`) whatever the base set grants that this program never reads. The merged
result must equal the program's mappings exactly -- `HealthConnectManifestScopeTest` enforces this
for every flavor registered in `ProgramCatalog` and will fail the build if a flavor's manifest is
missing or out of sync.

Examples:
- blood pressure: `READ_BLOOD_PRESSURE`, `READ_HEART_RATE`, plus selected context permissions --
  this is the base set, so no override file is needed;
- diabetes/glucose: base set minus `READ_HEART_RATE`, plus `READ_BLOOD_GLUCOSE`;
- pulse/oxygen: base set minus `READ_BLOOD_PRESSURE`/`READ_WEIGHT`, plus
  `READ_RESTING_HEART_RATE`/`READ_OXYGEN_SATURATION`;
- mood: base set minus `READ_BLOOD_PRESSURE`/`READ_HEART_RATE`/`READ_WEIGHT`.

See [health-connect-permissions.md](health-connect-permissions.md) for the full mechanism and the
failure mode a missing override file causes.

## 12. Local Data And No-Backend Scope

Before release, verify:
- [local-data-scope.md](local-data-scope.md)
- [no-backend-scope.md](no-backend-scope.md)

The template is intentionally local-only. Do not add server, account, cloud sync, or remote AI requirements to the base template. If a derived app chooses to add a backend later, that is a separate product decision and must not block the local template.

## Files Normally Edited For A New App

- `app/program-flavors.json`
- `app/src/<flavor>/AndroidManifest.xml` (only if Health Connect mappings differ from the base set)
- `app/src/<flavor>/res/values/strings.xml`
- `app/src/<flavor>/res/drawable*`
- `app/src/<flavor>/res/mipmap*`
- `app/src/main/res/values*/strings.xml` (shared translatable keys)
- `app/src/main/java/com/medmonitoring/app/di/ProgramCatalog.kt`
- `app/src/main/java/com/medmonitoring/program/<your-program>/...`
- tests under `app/src/test/java/com/medmonitoring`

## Files Normally Not Edited

- shared screens in `app/src/main/java/com/medmonitoring/app`
- `core/storage`
- `core/reports`
- `core/reminders`
- `core/premium`
- `core/ui/components`
- common analytics engine code
- database migrations, except for intentional schema changes
