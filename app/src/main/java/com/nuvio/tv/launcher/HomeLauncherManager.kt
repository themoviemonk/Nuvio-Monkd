package com.nuvio.tv.launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class InstalledTvApp(
    val packageName: String,
    val label: String,
    val banner: Drawable?,
    val icon: Drawable?,
    val launchIntent: Intent
)

object HomeLauncherManager {
    private const val TAG = "HomeLauncherManager"
    private const val PREFS_NAME = "themoviemonk_launcher"
    private const val KEY_LAUNCH_ON_BOOT = "launch_on_boot"
    const val HOME_ACTIVITY_CLASS = "com.nuvio.tv.launcher.HomeLauncherActivity"

    private val _launcherModeFlow = MutableStateFlow(false)
    val launcherModeFlow: StateFlow<Boolean> = _launcherModeFlow.asStateFlow()

    fun refreshLauncherModeState(context: Context): Boolean {
        val enabled = isLauncherModeEnabled(context)
        _launcherModeFlow.value = enabled
        return enabled
    }

    fun homeComponent(context: Context): ComponentName =
        ComponentName(context.packageName, HOME_ACTIVITY_CLASS)

    fun isLauncherModeEnabled(context: Context): Boolean {
        val state = runCatching {
            context.packageManager.getComponentEnabledSetting(homeComponent(context))
        }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    fun setLauncherModeEnabled(context: Context, enabled: Boolean): Boolean {
        return runCatching {
            context.packageManager.setComponentEnabledSetting(
                homeComponent(context),
                if (enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                },
                PackageManager.DONT_KILL_APP
            )
            _launcherModeFlow.value = enabled
            true
        }.onFailure {
            Log.w(TAG, "Failed to set launcher mode=$enabled: ${it.message}")
        }.getOrDefault(false)
    }

    fun isCurrentlyDefaultLauncher(context: Context): Boolean {
        return runCatching {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
            }
            val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            resolved?.activityInfo?.packageName == context.packageName
        }.getOrDefault(false)
    }

    /**
     * Enables the HOME activity component and tries to open Android's Default Home App picker.
     * Returns true if a system Home settings/chooser screen was opened, false if the device
     * (e.g. Amazon Fire OS) blocks the system Home picker.
     */
    fun openDefaultHomePicker(context: Context): Boolean {
        setLauncherModeEnabled(context, true)

        val candidates = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        for (intent in candidates) {
            val canHandle = runCatching {
                intent.resolveActivity(context.packageManager) != null
            }.getOrDefault(false)
            if (canHandle) {
                val started = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (started) return true
            }
        }
        return false
    }

    fun openDeviceSettings(context: Context): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            // Fire TV Settings fallback if standard ACTION_SETTINGS is restricted
            context.packageManager.getLaunchIntentForPackage("com.amazon.tv.settings.v2")?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            context.packageManager.getLaunchIntentForPackage("com.amazon.tv.settings")?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ).filterNotNull()
        for (intent in intents) {
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }

    fun openSettingsAction(context: Context, action: String): Boolean {
        val direct = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (runCatching { context.startActivity(direct); true }.getOrDefault(false)) {
            return true
        }
        return openDeviceSettings(context)
    }

    fun isLaunchOnBootEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LAUNCH_ON_BOOT, false)

    fun setLaunchOnBootEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LAUNCH_ON_BOOT, enabled)
            .apply()
    }

    fun adbCommand(context: Context): String =
        "adb shell cmd package set-home-activity ${context.packageName}/$HOME_ACTIVITY_CLASS"

    fun loadInstalledTvApps(context: Context): List<InstalledTvApp> {
        val pm = context.packageManager
        val seen = linkedMapOf<String, InstalledTvApp>()

        fun collectForCategory(category: String) {
            val query = Intent(Intent.ACTION_MAIN).apply { addCategory(category) }
            val matches = runCatching { pm.queryIntentActivities(query, 0) }.getOrDefault(emptyList())
            for (ri in matches) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || pkg in seen) continue
                val launch = pm.getLeanbackLaunchIntentForPackage(pkg)
                    ?: pm.getLaunchIntentForPackage(pkg)
                    ?: continue
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val label = runCatching { ri.loadLabel(pm)?.toString()?.trim() }.getOrNull()
                    ?.takeIf { it.isNotEmpty() } ?: pkg
                val banner = runCatching {
                    ri.activityInfo?.loadBanner(pm)
                        ?: ri.activityInfo?.applicationInfo?.loadBanner(pm)
                        ?: pm.getApplicationBanner(pkg)
                }.getOrNull()
                val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                seen[pkg] = InstalledTvApp(
                    packageName = pkg,
                    label = label,
                    banner = banner,
                    icon = icon,
                    launchIntent = launch
                )
            }
        }

        // Prefer Leanback TV apps first, then any standard launchable apps (e.g. Downloader, VPNs).
        collectForCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        collectForCategory(Intent.CATEGORY_LAUNCHER)

        return seen.values.sortedBy { it.label.lowercase() }
    }
}

class BootLaunchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }
        if (!HomeLauncherManager.isLaunchOnBootEnabled(context)) return
        runCatching {
            val launch = context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)
                ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(context, com.nuvio.tv.MainActivity::class.java)
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(launch)
        }
    }
}
