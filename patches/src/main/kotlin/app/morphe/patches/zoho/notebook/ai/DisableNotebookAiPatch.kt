package app.morphe.patches.zoho.notebook.ai

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK
import com.android.tools.smali.dexlib2.AccessFlags

private const val USER_PREFERENCES = "Lcom/zoho/notebook/db/app/helper/UserPreferences;"

private fun booleanGetter(definingClass: String, name: String) = Fingerprint(
    definingClass = definingClass,
    name = name,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf()
)

/**
 * The app already has an "AI turned off" state, used when a Zoho org admin
 * disables Notebook AI. These getters are what the app reads to decide that,
 * so forcing them to false makes the app hide AI everywhere it checks:
 *
 * - isNbAiAllowed: master switch. Hides the Notebook AI settings entry and feeds
 *   IAUtils.isNotebookIAAvailable(), which gates AI in ~35 places (editor AI actions,
 *   AI tag suggestions, mind map, note/notebook menus, sketch, tasks, smart transcript menu).
 * - isNotebookAIAvailable / isNotebookAIAvailableOrg: personal and org availability.
 * - isNbAiEnable: user-level enable flag.
 * - isEnableZiaSuggestion: Zia suggestions while creating notes.
 * - isEnableOnDeviceAI: on-device Gemini Nano.
 * - isAskZiaTokenEnabled: Ask Zia / bring-your-own-key entry points.
 *
 * These are getters over server-synced preferences, so patching the getters
 * (rather than the stored values) means a sync can't turn AI back on.
 */
@Suppress("unused")
val disableNotebookAiPatch = patch(
    name = "Disable Notebook AI",
    description = "Removes Notebook AI / Zia features: AI actions in the editor and menus, AI tag " +
            "suggestions, mind maps, smart transcripts, on-device Gemini Nano, the AI settings " +
            "page, and the Ask Zia home screen widget."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    execute {
        listOf(
            "isNbAiAllowed",
            "isNbAiEnable",
            "isNotebookAIAvailable",
            "isNotebookAIAvailableOrg",
            "isEnableZiaSuggestion",
            "isEnableOnDeviceAI",
            "isAskZiaTokenEnabled",
        ).forEach { name ->
            booleanGetter(USER_PREFERENCES, name).method.returnEarly(false)
        }

        // Belt and braces: the two derived checks most of the UI calls directly.
        booleanGetter("Lcom/zoho/notebook/utils/IAUtils;", "isNotebookIAAvailable")
            .method.returnEarly(false)
        booleanGetter("Lcom/zoho/notebook/utils/IAUtils;", "isNotebookAIPreferenceEnabled")
            .method.returnEarly(false)

        // Editor/task AI paths check this before going online, so it gets an extra block.
        booleanGetter("Lcom/zoho/notebook/ia/GeminiNanoUtils;", "isGeminiModelAvailable")
            .method.returnEarly(false)

        resourceXml("AndroidManifest.xml").use { manifest ->
            // Disable the "Ask Zia" home screen widget so it no longer shows in the widget picker.
            manifest.elements("application").first().elements("receiver")
                .filter { it.attribute("android:name") == "com.zoho.notebook.appwidget.glance.NotebookAIWidgetReceiver" }
                .forEach { it.setAttribute("android:enabled", "false") }
        }
    }
}
