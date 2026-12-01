package app.morphe.patches.zoho.notebook.performance

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK

@Suppress("unused")
val disableAppticsPatch = patch(
    name = "Disable Apptics analytics",
    description = "Stops the Zoho Apptics SDK (usage analytics, crash reporting, screen tracking, " +
            "in-app update prompts) from starting. All of the app's own analytics calls are " +
            "already gated on Apptics being initialised, so they turn into no-ops."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    execute {
        // isAppticsInitialized stays false, so Analytics.canUseApptics() returns false everywhere.
        InitAppticsSdkFingerprint.method.returnEarly()

        // The one unguarded call into Apptics on the main screen.
        CheckAndShowVersionAlertFingerprint.method.returnEarly()
    }
}

@Suppress("unused")
val disableResourceSizeScanPatch = patch(
    name = "Disable attachment size scan",
    description = "Stops the app from walking every note and attachment each time it opens or " +
            "closes, which it only does to write one debug log line."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    execute {
        LogOverallLocalResourceSizeFingerprint.method.returnEarly()
    }
}

@Suppress("unused")
val disableLargeHeapPatch = patch(
    name = "Disable large heap",
    description = "Removes android:largeHeap so the app runs with the normal memory limit. Can " +
            "lower memory use and GC pauses, but very large notes or sketches may hit " +
            "out-of-memory errors.",
    default = false
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("application").first().removeAttribute("android:largeHeap")
        }
    }
}
