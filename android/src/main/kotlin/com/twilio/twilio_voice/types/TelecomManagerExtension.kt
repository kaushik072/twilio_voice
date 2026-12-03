package com.twilio.twilio_voice.types

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import java.util.Locale
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.content.PermissionChecker
import com.twilio.twilio_voice.service.TVConnectionService
import com.twilio.twilio_voice.types.ContextExtension.appName
import com.twilio.twilio_voice.types.ContextExtension.hasReadPhoneNumbersPermission
import com.twilio.twilio_voice.types.ContextExtension.hasReadPhoneStatePermission
import com.twilio.twilio_voice.R
import com.twilio.twilio_voice.call.TVParameters

object TelecomManagerExtension {

    /**
     *  Register a phone account with the system telecom manager
     *  @param ctx application context
     *  @param phoneAccountHandle The handle for the phone account
     *  @param label The label for the phone account
     *  @param shortDescription The short description for the phone account
     */
    private const val SELF_MANAGED_HANDLE_SUFFIX = "_self_managed"

    @RequiresPermission(value = "android.permission.READ_PHONE_STATE")
    fun TelecomManager.registerPhoneAccount(ctx: Context, phoneAccountHandle: PhoneAccountHandle) {
        // Remove legacy CAPABILITY_CALL_PROVIDER handle ("$appName") so Telecom cleanly uses
        // the auto-enabled CAPABILITY_SELF_MANAGED account without duplicate/stale accounts.
        val legacyHandle = getLegacyPhoneAccountHandle(ctx)
        if (legacyHandle != phoneAccountHandle) {
            try {
                if (getPhoneAccount(legacyHandle) != null) {
                    Log.i("TelecomManager", "Unregistering legacy CallProvider PhoneAccount: $legacyHandle")
                    unregisterPhoneAccount(legacyHandle)
                }
            } catch (e: Exception) {
                Log.w("TelecomManager", "Could not unregister legacy PhoneAccount $legacyHandle: $e")
            }
        }

        val label = ctx.getString(R.string.phone_account_name).ifEmpty {
            ctx.appName
        }
        val description = ctx.getString(R.string.phone_account_desc).ifEmpty {
            "Provides calling services for $label"
        }

        // Self-managed VoIP calls are auto-enabled by Android Telecom (no manual Calling Accounts
        // toggle required) and render via our app's CallStyle notifications + full-screen lockscreen UI.
        val phoneAccount = PhoneAccount.builder(phoneAccountHandle, label)
            .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
            .setShortDescription(description)
            .setIcon(Icon.createWithResource(ctx, ctx.applicationInfo.icon))
            .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
            .build()

        registerPhoneAccount(phoneAccount)
    }

    fun TelecomManager.openPhoneAccountSettings(activity: Activity) {
        if (launchTelecomEnablePreference(activity)) {
            return
        }

        val packageManager = activity.packageManager
        val candidateIntents = buildList {
            addAll(manufacturerSpecificIntents(activity))
            add(Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
            add(Intent(Settings.ACTION_SETTINGS))
        }

        candidateIntents.forEach { baseIntent ->
            val intent = Intent(baseIntent).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                if (component == null) {
                    resolveSystemComponent(packageManager, baseIntent)?.let { component = it }
                }
            }

            if (canHandleIntent(packageManager, intent)) {
                try {
                    activity.startActivity(intent)
                    return
                } catch (error: Exception) {
                    Log.w("TelecomManager", "openPhoneAccountSettings: failed to launch ${intent.action}: ${error.message}")
                }
            }
        }

        Log.e("TelecomManager", "openPhoneAccountSettings: Unable to find compatible settings activity.")
    }

    private fun TelecomManager.launchTelecomEnablePreference(activity: Activity): Boolean {
        val manufacturer = Build.MANUFACTURER?.lowercase(Locale.US).orEmpty()
        val brand = Build.BRAND?.lowercase(Locale.US).orEmpty()
        val targets = setOf("samsung", "oneplus", "realme", "oppo")

        if (manufacturer !in targets && brand !in targets) {
            return false
        }

        val baseIntent = Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS).apply {
            component = ComponentName(
                "com.android.server.telecom",
                "com.android.server.telecom.settings.EnableAccountPreferenceActivity"
            )
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }

        return try {
            activity.startActivity(baseIntent)
            true
        } catch (error: Exception) {
            Log.w(
                "TelecomManager",
                "launchTelecomEnablePreference: primary component failed: ${error.message}"
            )

            tryLegacyTelecomIntent(activity)
        }
    }

    private fun tryLegacyTelecomIntent(activity: Activity): Boolean {
        return try {
            val fallbackIntent = Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            activity.startActivity(fallbackIntent)
            true
        } catch (fallbackError: Exception) {
            Log.w(
                "TelecomManager",
                "tryLegacyTelecomIntent: fallback intent failed: ${fallbackError.message}"
            )
            false
        }
    }

    private fun manufacturerSpecificIntents(activity: Activity): List<Intent> {
        val manufacturer = Build.MANUFACTURER?.lowercase(Locale.US).orEmpty()
        val brand = Build.BRAND?.lowercase(Locale.US).orEmpty()

        if (manufacturer !in setOf("oppo", "realme") && brand !in setOf("oppo", "realme")) {
            return emptyList()
        }

        val components = listOf(
            ComponentName("com.android.settings", "com.android.settings.Settings\$DefaultAppSettingsActivity"),
            ComponentName("com.coloros.phonemanager", "com.coloros.phonemanager.defaultapp.DefaultAppManagerActivity"),
            ComponentName("com.coloros.phonemanager", "com.coloros.phonemanager.defaultapp.DefaultAppListActivity"),
            ComponentName("com.coloros.phonemanager", "com.coloros.phonemanager.defaultapp.DefaultAppEntryActivity")
        )

        val explicitIntents = components.map { componentName ->
            Intent(Intent.ACTION_VIEW).apply { component = componentName }
        }

        val packagedDefaultAppsIntent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
            `package` = "com.android.settings"
        }

        return explicitIntents + packagedDefaultAppsIntent
    }

    private fun resolveSystemComponent(packageManager: PackageManager, intent: Intent): ComponentName? {
        val matches = packageManager.queryIntentActivities(intent, 0)
        val preferred = matches.firstOrNull { resolveInfo ->
            resolveInfo.activityInfo?.applicationInfo?.flags?.and(ApplicationInfo.FLAG_SYSTEM) != 0
        } ?: matches.firstOrNull()

        return preferred?.activityInfo?.let { activityInfo ->
            ComponentName(activityInfo.packageName, activityInfo.name)
        }
    }

    private fun canHandleIntent(packageManager: PackageManager, intent: Intent): Boolean {
        return intent.resolveActivity(packageManager) != null
    }


    /**
     * Check if a phone account has been registered with the system telecom manager
     * @param ctx application context
     * @param name The name of the componentName Class (i.e. ConnectionService)
     */
    @RequiresPermission(value = "android.permission.READ_PHONE_STATE")
    fun TelecomManager.hasCallCapableAccount(ctx: Context, name: String): Boolean {
        if (!canReadPhoneState(ctx)) return false
        try {
            val handle = getPhoneAccountHandle(ctx)
            val account = getPhoneAccount(handle)
            if (account != null && account.isEnabled && (account.capabilities and PhoneAccount.CAPABILITY_SELF_MANAGED) != 0) {
                return true
            }
        } catch (e: Exception) {
            Log.w(TVConnectionService.TAG, "hasCallCapableAccount: getPhoneAccount check note: $e")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                if (selfManagedPhoneAccounts.any { it.componentName.className == name }) {
                    return true
                }
            } catch (e: Exception) {
                Log.w(TVConnectionService.TAG, "hasCallCapableAccount: selfManagedPhoneAccounts check note: $e")
            }
        }
        return callCapablePhoneAccounts.any { it.componentName.className == name }
    }

    fun TelecomManager.getLegacyPhoneAccountHandle(ctx: Context): PhoneAccountHandle {
        val componentName = ComponentName(ctx, TVConnectionService::class.java)
        return PhoneAccountHandle(componentName, ctx.appName)
    }

    /**
     * Get the [PhoneAccountHandle] for the app
     * @param ctx application context
     * @return PhoneAccountHandle The phone account handle for the app
     */
    fun TelecomManager.getPhoneAccountHandle(ctx: Context): PhoneAccountHandle {
        val accountId = "${ctx.appName}$SELF_MANAGED_HANDLE_SUFFIX"
        val componentName = ComponentName(ctx, TVConnectionService::class.java)

        Log.d(TVConnectionService.TAG, "getPhoneAccountHandle: Get PhoneAccountHandle with name: $accountId, componentName: $componentName")
        return PhoneAccountHandle(componentName, accountId)
    }

    /**
     * Check if the app has the READ_PHONE_STATE permission
     * @param ctx application context
     * @return Boolean True if the app has the READ_PHONE_STATE permission
     */
    fun TelecomManager.canReadPhoneState(ctx: Context): Boolean {
        return ctx.hasReadPhoneStatePermission()
    }

    /**
     * Check if the app has the READ_PHONE_NUMBERS permission
     * @param ctx application context
     * @return Boolean True if the app has the READ_PHONE_NUMBERS permission
     */
    fun TelecomManager.canReadPhoneNumbers(ctx: Context): Boolean {
        return ctx.hasReadPhoneNumbersPermission()
    }

    @RequiresPermission(value = "android.permission.READ_PHONE_STATE")
    fun TelecomManager.isOnCall(ctx: Context): Boolean {
        if (!canReadPhoneState(ctx)) return false
        return if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.O) isInCall else isInManagedCall
    }
}