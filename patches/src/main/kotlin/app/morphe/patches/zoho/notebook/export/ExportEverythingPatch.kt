package app.morphe.patches.zoho.notebook.export

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/zoho/notebook/export/ExportEverything;"

/**
 * SettingsViewNavBar(BaseActivity) inflates settings_view.xml in init() and adds it to itself.
 * The "Export notes" row (server export, signed-in + online only) lives in the LinearLayout
 * R.id.export_container. The extension adds its own row to that container.
 */
internal object SettingsViewConstructorFingerprint : app.morphe.patcher.Fingerprint(
    definingClass = "Lcom/zoho/notebook/views/SettingsViewNavBar;",
    name = "<init>",
    returnType = "V",
    parameters = listOf("Lcom/zoho/notebook/activities/BaseActivity;")
)

@Suppress("unused")
val exportEverythingPatch = patch(
    name = "Export everything (in-app)",
    description = "Adds \"Export everything (offline)\" to Settings. Writes every notebook, " +
            "collection and note on the phone, with attachments, tags, reminders and dates, to a ZIP " +
            "in Downloads. Formats: Markdown, HTML, plain text, JSON. Works signed out and offline."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    extendWith("extensions/zoho/notebook-export.mpe")

    execute {
        SettingsViewConstructorFingerprint.method.apply {
            val index = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
            // p0 = this (a FrameLayout), already fully constructed: init() has run.
            addInstructions(
                index,
                "invoke-static { p0 }, $EXTENSION_CLASS->install(Landroid/widget/FrameLayout;)V"
            )
        }
    }
}
package app.morphe.patches.zoho.notebook.export

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/zoho/notebook/export/ExportEverything;"

/**
 * SettingsViewNavBar(BaseActivity) inflates settings_view.xml in init() and adds it to itself.
 * The "Export notes" row (server export, signed-in + online only) lives in the LinearLayout
 * R.id.export_container. The extension adds its own row to that container.
 */
private object SettingsViewConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/zoho/notebook/views/SettingsViewNavBar;",
    name = "<init>",
    returnType = "V",
    parameters = listOf("Lcom/zoho/notebook/activities/BaseActivity;")
)

@Suppress("unused")
val exportEverythingPatch = patch(
    name = "Export everything (in-app)",
    description = "Adds \"Export everything (offline)\" to Settings. Writes every notebook, " +
            "collection and note on the phone, with attachments, tags, reminders and dates, to a ZIP " +
            "in Downloads. Formats: Markdown, HTML, plain text, JSON. Works signed out and offline."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    extendWith("extensions/zoho/notebook-export.mpe")

    execute {
        SettingsViewConstructorFingerprint.method.apply {
            val index = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
            // p0 = this (a FrameLayout), already fully constructed: init() has run.
            addInstructions(
                index,
                "invoke-static { p0 }, $EXTENSION_CLASS->install(Landroid/widget/FrameLayout;)V"
            )
        }
    }
}
package app.morphe.patches.zoho.notebook.export

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/zoho/notebook/export/ExportEverything;"

/**
 * SettingsViewNavBar(BaseActivity) inflates settings_view.xml in init() and adds it to itself.
 * The "Export notes" row (server export, signed-in + online only) lives in the LinearLayout
 * R.id.export_container. The extension adds its own row to that container.
 */
private object SettingsViewConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/zoho/notebook/views/SettingsViewNavBar;",
    name = "<init>",
    returnType = "V",
    parameters = listOf("Lcom/zoho/notebook/activities/BaseActivity;")
)

@Suppress("unused")
val exportEverythingPatch = patch(
    name = "Export everything (in-app)",
    description = "Adds \"Export everything (offline)\" to Settings. Writes every notebook, " +
            "collection and note on the phone, with attachments, tags, reminders and dates, to a ZIP " +
            "in Downloads. Formats: Markdown, HTML, plain text, JSON. Works signed out and offline."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    extendWith("extensions/zoho/notebook-export.mpe")

    execute {
        SettingsViewConstructorFingerprint.method.apply {
            val index = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
            // p0 = this (a FrameLayout), already fully constructed: init() has run.
            addInstructions(
                index,
                "invoke-static { p0 }, $EXTENSION_CLASS->install(Landroid/widget/FrameLayout;)V"
            )
        }
    }
}
