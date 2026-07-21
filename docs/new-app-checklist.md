# New App Checklist

This project ships one or more flavors from a single module: each flavor is an entry in
`app/program-flavors.json`, a `ProgramModuleDefinition` registered in
`app/src/main/java/com/medmonitoring/app/di/ProgramCatalog.kt`, and (when its Health Connect usage
differs from the blood-pressure reference) an `app/src/<flavor>/AndroidManifest.xml` override. All
four exist for every flavor before it's considered done -- a flavor missing the manifest override
is how the pulse flavor shipped broken; see [health-connect-permissions.md](health-connect-permissions.md).

- [ ] Entry added to `app/program-flavors.json` (`applicationId`, `program` id, `appName`).
- [ ] App label changed (`app/src/<flavor>/res/values/strings.xml`, `app_name`).
- [ ] Launcher icon and foreground mark added under `app/src/<flavor>/res/`.
- [ ] Deep-link scheme and `FileProvider` authority reviewed if the flavor needs its own.
- [ ] Program package created under `app/src/main/java/com/medmonitoring/program/<program>/`.
- [ ] New `ProgramModuleDefinition` registered in `ProgramCatalog.all`.
- [ ] Metrics and input blocks reviewed.
- [ ] Analytics rules reviewed.
- [ ] Graph config references valid metrics.
- [ ] Health Connect mappings (`integrations.healthConnectMappings`) are scoped to the vertical --
      only the record types this program actually reads or writes to context tags.
- [ ] `app/src/<flavor>/AndroidManifest.xml` created/updated so its merged Health Connect
      permissions equal the mappings above exactly (add what's missing, `tools:node="remove"`
      what's unused) -- do not assume inheriting the base manifest unchanged is correct.
- [ ] `HealthConnectManifestScopeTest` passes for the new flavor
      (`./gradlew testBloodpressureDebugUnitTest --tests "*HealthConnectManifestScopeTest"`).
- [ ] Every Health Connect mapping declares `complianceLabel` / `complianceReason` (renders in the
      in-app Sensor Laboratory settings section).
- [ ] AI prompt wording reviewed.
- [ ] Premium product IDs and policy reviewed.
- [ ] Base strings updated.
- [ ] Supported locales reviewed.
- [ ] No unintended blood-pressure labels remain.
- [ ] Config audit tests pass.
- [ ] Unit tests pass.
- [ ] Debug build assembles.
- [ ] App installs on Pixel 8 or target device.
- [ ] Privacy text and store metadata match the vertical.
