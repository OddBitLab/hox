package com.oddbitlab.hox

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.autofill.AutofillService
import android.view.autofill.AutofillManager

/** Settings › Keyboard's line naming Android's autofill service. Hox reads only the service's public
 * component and app label, never anything it fills. */
internal object AutofillSettings {
    /** The current service's app label, or null when Android has none. Package visibility can hide a
     * direct application lookup, so the autofill-service query declared in the manifest is the fallback. */
    fun serviceLabel(context: Context): String? {
        val component = context.getSystemService(AutofillManager::class.java)?.autofillServiceComponentName ?: return null
        val pm = context.packageManager
        val info = applicationInfo(pm, component.packageName)
        return info?.let(pm::getApplicationLabel)?.toString() ?: component.packageName
    }

    @Suppress("DEPRECATION")
    private fun applicationInfo(pm: PackageManager, packageName: String): ApplicationInfo? {
        try { return pm.getApplicationInfo(packageName, 0) } catch (_: PackageManager.NameNotFoundException) {}
        return pm.queryIntentServices(Intent(AutofillService.SERVICE_INTERFACE), 0)
            .firstOrNull { it.serviceInfo?.packageName == packageName }?.serviceInfo?.applicationInfo
    }

    /** Android's chooser where one exists. Both chooser screens answer only an intent that carries a package;
     * without it Android finds no screen and the line would end in general Settings. HyperOS and other builds
     * have been missing individual settings actions, so each one is simply tried, general Settings last. */
    fun openChooser(context: Context): Boolean {
        val self = Uri.fromParts("package", context.packageName, null)
        val intents = buildList {
            add(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, self))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                add(Intent(Settings.ACTION_CREDENTIAL_PROVIDER, self))
            }
            add(Intent(Settings.ACTION_SETTINGS))
        }
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }
}
