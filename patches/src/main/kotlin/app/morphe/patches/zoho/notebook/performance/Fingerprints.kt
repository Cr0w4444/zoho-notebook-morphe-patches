package app.morphe.patches.zoho.notebook.performance

import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

// Zoho's own classes ship unobfuscated, so class + method name is a stable match.
// The string anchors are extra checks: if Zoho renames or rewrites a method,
// the fingerprint fails loudly instead of patching the wrong code.

/**
 * NoteBookApplication.initAppticsSDK()
 * Calls Apptics.init(), then sets tracking to USAGE_AND_CRASH_TRACKING_WITH_PII.
 * Every Analytics.logEvent / logScreen / recordException path checks
 * NoteBookBaseApplication.isAppticsInitialized, which only this method sets.
 */
internal object InitAppticsSdkFingerprint : Fingerprint(
    definingClass = "Lcom/zoho/notebook/NoteBookApplication;",
    name = "initAppticsSDK",
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf(),
    strings = listOf("Crash Rep Enabled")
)

/**
 * AppticsInAppUpdates.checkAndShowVersionAlert(AppCompatActivity)
 * Called without a guard from NoteBookActivity.runDeferredInitViewsHousekeeping().
 * With Apptics never initialised it would hit an uninitialised SDK, and on a
 * patched build it would only nag you to install the stock version.
 */
internal object CheckAndShowVersionAlertFingerprint : Fingerprint(
    definingClass = "Lcom/zoho/apptics/appupdates/AppticsInAppUpdates;",
    name = "checkAndShowVersionAlert",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroidx/appcompat/app/AppCompatActivity;")
)

/**
 * ZNoteDataHelper.logOverallLocalResourceSizeSessionEvent(String)
 * Runs on every app foreground AND background (NoteBookApplication.onBecameForeground /
 * onBecameBackgroundAfterValidation). It loads every non-trashed ZNote, lazily loads
 * each note's resources (one query per note), stats every attachment file, and then
 * only writes the total to a debug log tagged RESOURCE_CLEANUP.
 */
internal object LogOverallLocalResourceSizeFingerprint : Fingerprint(
    definingClass = "Lcom/zoho/notebook/nb_data/helper/ZNoteDataHelper;",
    name = "logOverallLocalResourceSizeSessionEvent",
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    strings = listOf(" overallLocalResourceSize=")
)
