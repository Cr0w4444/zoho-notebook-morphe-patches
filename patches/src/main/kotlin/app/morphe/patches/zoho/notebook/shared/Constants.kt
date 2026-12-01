package app.morphe.patches.zoho.notebook.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

internal object Constants {
    val COMPATIBILITY_ZOHO_NOTEBOOK = Compatibility(
        name = "Zoho Notebook",
        packageName = "com.zoho.notebook",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0x206CB4,
        signatures = setOf(
            // SHA-256 of the Play Store signing certificate (v2/v3 block of base.apk).
            "a9d6d0a2afdb15849b8cd31d51fe73b8e1b170baa570c2f8f2a3f8652829cbbd"
        ),
        targets = listOf(
            AppTarget(
                version = "7.0.2", // versionCode 92538
                minSdk = 24,
                isExperimental = true
            )
        )
    )
}
