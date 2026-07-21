package com.medmonitoring

import com.medmonitoring.app.di.ProgramCatalog
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every product flavor's manifest must declare exactly the Health Connect read permissions its
 * program's `healthConnectMappings` actually use: no more (Play's Health Connect permissions
 * review flags a requested-but-unused data type as undisclosed collection -- this is why
 * blood-pressure was rejected before its manifest was scoped down) and no fewer (a missing
 * permission can never be granted, so that record type silently returns nothing at runtime).
 *
 * A new flavor inherits app/src/main/AndroidManifest.xml (the blood-pressure reference set) by
 * default. If its program reads a different set of Health Connect record types, it MUST add
 * app/src/<flavor>/AndroidManifest.xml pruning/adding permissions to match -- see
 * docs/health-connect-permissions.md. This test is what catches a flavor that forgot to.
 */
class HealthConnectManifestScopeTest {
    private val flavorDirForProgram = mapOf(
        "blood-pressure-monitor" to "bloodpressure",
        "diabetes-glucose-monitor" to "glucose",
        "mood-energy-monitor" to "mood",
        "pulse-oxygen-monitor" to "pulse"
    )

    // Background access is controlled by integrations.backgroundReadEnabled, not by individual
    // healthConnectMappings entries, so it's out of scope for this per-record-type comparison.
    private val backgroundPermission = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

    @Test
    fun everyFlavorManifestMatchesItsProgramsHealthConnectMappings() {
        val baseHealthPermissions = healthPermissionOverrides(File("src/main/AndroidManifest.xml")).keys

        ProgramCatalog.all.forEach { module ->
            val program = module.program
            val flavor = flavorDirForProgram[program.programId]
                ?: error(
                    "No flavor directory registered for program '${program.programId}'. " +
                        "Add it to flavorDirForProgram in this test so its manifest gets checked."
                )

            val required = program.integrations.healthConnectMappings
                .map { "android.permission.health.READ_${it.recordType.name}" }
                .toSet()

            val overrideFile = File("src/$flavor/AndroidManifest.xml")
            val declared = if (overrideFile.exists()) {
                val overrides = healthPermissionOverrides(overrideFile)
                (baseHealthPermissions - overrides.filterValues { !it }.keys) + overrides.filterValues { it }.keys
            } else {
                baseHealthPermissions
            }

            assertEquals(
                "Program '${program.programId}' (app/src/$flavor/AndroidManifest.xml, merged with the base " +
                    "manifest) must declare exactly the Health Connect permissions its healthConnectMappings " +
                    "read -- add a tools:node=\"remove\" entry for anything unused, and a plain <uses-permission> " +
                    "for anything missing.",
                required,
                declared
            )
        }
    }

    /** health.READ_* uses-permission names in [file], mapped to false if declared with tools:node="remove". */
    private fun healthPermissionOverrides(file: File): Map<String, Boolean> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("uses-permission")
        val result = mutableMapOf<String, Boolean>()
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as org.w3c.dom.Element
            val name = element.getAttribute("android:name")
            if (!name.startsWith("android.permission.health.READ_") || name == backgroundPermission) continue
            val removed = element.getAttribute("tools:node") == "remove"
            result[name] = !removed
        }
        return result
    }
}
