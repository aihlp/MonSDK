# Health Connect permissions by product flavor

Health Connect permissions must match the active flavor's program **exactly**: no permission the
program never reads, and no permission the program reads but never declares. Play's Health Connect
permissions review flags the first case as undisclosed data collection; the second case is a
functional bug, because Android will never grant a runtime permission the manifest doesn't declare
-- that record type silently returns nothing.

## How permission scoping actually works here

- `app/src/main/AndroidManifest.xml` is the **blood-pressure reference manifest**: it declares
  `READ_BLOOD_PRESSURE`, `READ_HEART_RATE`, `READ_STEPS`, `READ_EXERCISE`, `READ_SLEEP`,
  `READ_WEIGHT`, `READ_HEALTH_DATA_IN_BACKGROUND`. Every flavor merges this manifest in.
- The permissions actually *requested* at runtime are never hand-maintained -- they're computed by
  `HealthConnectDataSource.requiredPermissions` directly from the active program's
  `integrations.healthConnectMappings` (see `PulseDefinitions.kt`, `DiabetesDefinitions.kt`, etc.).
- Because a permission must be manifest-declared before it can ever be requested, **each flavor's
  merged manifest must declare precisely the permission set implied by its own
  `healthConnectMappings`** -- not a superset, not a subset.

## Per-flavor manifest overrides

The bloodpressure flavor needs no override: its program's `healthConnectMappings` (blood pressure,
heart rate, steps, exercise, sleep, weight) is exactly the base set.

Every other flavor needs `app/src/<flavor>/AndroidManifest.xml` that:
- removes (`tools:node="remove"`) any base permission its program doesn't map;
- adds a plain `<uses-permission>` for any permission its program maps that the base manifest
  doesn't already grant.

```xml
<!-- app/src/<flavor>/AndroidManifest.xml -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <!-- Add anything this program reads that the base (BP reference) manifest doesn't have. -->
    <uses-permission android:name="android.permission.health.READ_BLOOD_GLUCOSE" />

    <!-- Remove anything the base manifest grants that this program never reads. -->
    <uses-permission
        android:name="android.permission.health.READ_HEART_RATE"
        tools:node="remove" />
</manifest>
```

Existing examples: `app/src/glucose/AndroidManifest.xml`, `app/src/mood/AndroidManifest.xml`,
`app/src/pulse/AndroidManifest.xml`.

## The failure mode that actually happened

A new flavor (`pulse`) shipped without an `app/src/pulse/AndroidManifest.xml` at all, so it
silently inherited the full base set. It over-requested `READ_BLOOD_PRESSURE` and `READ_WEIGHT` --
permissions its program never reads, the same category of problem that got the *blood-pressure*
manifest rejected before it was scoped down -- and it never declared `READ_RESTING_HEART_RATE` or
`READ_OXYGEN_SATURATION`, which two of its own primary metrics actually need. There is no compiler
error for a missing manifest file; nothing catches this except deliberately checking for it.

## Required handoff test

For every new or changed flavor:

- [ ] list every Health Connect record type the program reads in `integrations.healthConnectMappings`;
- [ ] create or update `app/src/<flavor>/AndroidManifest.xml` so its merged permission set equals
      that list exactly;
- [ ] run `HealthConnectManifestScopeTest`
      (`./gradlew testBloodpressureDebugUnitTest --tests "*HealthConnectManifestScopeTest"`) --
      it asserts this equality for every flavor registered in `ProgramCatalog` and fails the build
      the same way it would have caught the pulse gap above;
- [ ] confirm every mapping declares a non-empty `complianceLabel` / `complianceReason` -- this is
      what renders in the in-app Sensor Laboratory / Health Connect settings section
      (`SensorLaboratory.kt`) and is what satisfies Play's "explain why you use this permission"
      requirement.
