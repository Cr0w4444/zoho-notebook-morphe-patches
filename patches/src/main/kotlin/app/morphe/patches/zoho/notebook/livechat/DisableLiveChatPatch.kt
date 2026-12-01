package app.morphe.patches.zoho.notebook.livechat

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.zoho.notebook.shared.Constants.COMPATIBILITY_ZOHO_NOTEBOOK
import com.android.tools.smali.dexlib2.Opcode

private const val LIVE_SUPPORT_HELPER = "Lcom/zoho/notebook/common/livechat/LiveSupportHelper;"
private const val HELP_ACTIVITY = "Lcom/zoho/notebook/activities/HelpFeedbackActivity;"
private const val HELP_BINDING = "Lcom/zoho/notebook/databinding/ActivityHelpFeedbackBinding;"

private fun method(definingClass: String, name: String, vararg parameters: String) = Fingerprint(
    definingClass = definingClass,
    name = name,
    parameters = parameters.toList()
)

/**
 * Turns off Zoho SalesIQ ("Mobilisten") live chat completely.
 *
 * The SDK classes stay in the APK: R8 merged some of the app's own lambdas into
 * the SalesIQ package (e.g. com.zoho.livechat.android.ui.fragments.e), so deleting
 * the package would break unrelated code. Instead every way into the SDK is cut:
 *
 * 1. Manifest: MobilistenInitProvider is disabled. It's a ContentProvider, so Android
 *    ran it on every process start, before the app's own code.
 * 2. LiveSupportHelper: init, visitor registration, and push hooks all no-op.
 * 3. Help & Feedback screen: the "Live chat" row is hidden and its handlers no-op.
 */
@Suppress("unused")
val disableLiveChatPatch = patch(
    name = "Disable live chat",
    description = "Removes Zoho SalesIQ live support chat: stops the SDK from starting with the " +
            "app, blocks its push notifications, and hides the Live chat option in Help & Feedback."
) {
    compatibleWith(COMPATIBILITY_ZOHO_NOTEBOOK)

    execute {
        // region LiveSupportHelper

        listOf(
            method(LIVE_SUPPORT_HELPER, "scheduleInitializeLiveSupport", "Landroid/app/Application;"),
            method(LIVE_SUPPORT_HELPER, "ensureInitialized", "Landroid/app/Application;"),
            method(LIVE_SUPPORT_HELPER, "initializeLiveSupport", "Landroid/app/Application;"),
            method(LIVE_SUPPORT_HELPER, "registerVisitor"),
            method(LIVE_SUPPORT_HELPER, "unregisterVisitor", "Landroid/app/Application;"),
            method(LIVE_SUPPORT_HELPER, "enablePush", "Ljava/lang/String;"),
            method(
                LIVE_SUPPORT_HELPER, "handleZohoSalesIQNotification",
                "Landroid/content/Context;", "Ljava/util/Map;"
            ),
        ).forEach { it.method.returnEarly() }

        // Never claim an FCM message as a SalesIQ one.
        method(LIVE_SUPPORT_HELPER, "isZohoSalesIQNotification", "Ljava/util/Map;")
            .method.returnEarly(false)

        // endregion

        // region Help & Feedback screen

        listOf(
            method(HELP_ACTIVITY, "initAndOpenLiveChat"),
            method(HELP_ACTIVITY, "openLiveChat"),
            method(HELP_ACTIVITY, "startLiveChat", "Ljava/lang/String;"),
        ).forEach { it.method.returnEarly() }

        // Hide the row at the end of onCreate. onCreate has a single return-void and
        // .locals 2; v0, v1 and p1 (the Bundle) are all dead at that point.
        method(HELP_ACTIVITY, "onCreate", "Landroid/os/Bundle;").method.apply {
            val returnIndex = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }

            addInstructions(
                returnIndex,
                """
                    invoke-direct { p0 }, $HELP_ACTIVITY->getBinding()$HELP_BINDING
                    move-result-object v0
                    const/16 v1, 0x8
                    iget-object p1, v0, $HELP_BINDING->liveChat:Lcom/zoho/notebook/nb_core/widgets/CustomTextView;
                    invoke-virtual { p1, v1 }, Landroid/view/View;->setVisibility(I)V
                    iget-object p1, v0, $HELP_BINDING->liveChatPremiumBadge:Landroid/widget/ImageView;
                    invoke-virtual { p1, v1 }, Landroid/view/View;->setVisibility(I)V
                    iget-object p1, v0, $HELP_BINDING->chatSeparation:Landroidx/legacy/widget/Space;
                    invoke-virtual { p1, v1 }, Landroid/view/View;->setVisibility(I)V
                """
            )
        }

        // endregion

        // region Manifest

        resourceXml("AndroidManifest.xml").use { manifest ->
            // A disabled provider is never instantiated, so its onCreate() never runs.
            manifest.elements("application").first().elements("provider")
                .filter { it.attribute("android:name") == "com.zoho.livechat.android.provider.MobilistenInitProvider" }
                .forEach { it.setAttribute("android:enabled", "false") }
        }

        // endregion
    }
}
