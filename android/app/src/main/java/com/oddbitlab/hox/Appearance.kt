package com.oddbitlab.hox

import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources

/** Settings › Theme (Hox): the app and the keyboard follow the phone, or stay dark or light whatever the phone does.
 * Android keeps the choice for the app itself (UiModeManager.setApplicationNightMode, Android 12 and later), so
 * every Hox screen and the keyboard read values-night or values as they would with the phone set that way. */
internal enum class Theme(val label: Int, private val night: Int, val uiMode: Int?) {
    System(R.string.theme_system, UiModeManager.MODE_NIGHT_AUTO, null),
    Dark(R.string.theme_dark, UiModeManager.MODE_NIGHT_YES, Configuration.UI_MODE_NIGHT_YES),
    Light(R.string.theme_light, UiModeManager.MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_NO);

    companion object {
        const val FILE = "appearance"
        const val KEY = "theme"
        fun current(context: Context): Theme =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
                ?.let { name -> entries.firstOrNull { it.name == name } } ?: System
        fun choose(context: Context, theme: Theme) {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, theme.name).apply()
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(theme.night)
        }
    }
}

/** The keyboard's own resources in Settings › Theme's mode: Android applies the app's night mode to its screens but
 * not to the keyboard, so the keyboard reads its colours through this, built again whenever Android's configuration
 * (size, rotation, the phone's own mode) or the choice changes. Same as phone passes Android's resources through. */
internal class ThemedContext(base: Context) : ContextWrapper(base) {
    private val prefs = base.getSharedPreferences(Theme.FILE, Context.MODE_PRIVATE)
    @Volatile private var theme = Theme.current(base)
    private var builtFor: Configuration? = null
    private var built: Resources? = null
    private var style = 0
    private var builtThemeFor: Resources? = null
    private var builtTheme: Resources.Theme? = null
    // Kept here: SharedPreferences holds its listeners weakly.
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Theme.KEY) { theme = Theme.current(baseContext); onChange?.invoke() }
    }
    /** Called on the main thread after Settings › Theme changes, to draw the keyboard again. */
    var onChange: (() -> Unit)? = null
    init { prefs.registerOnSharedPreferenceChangeListener(changed) }

    /** InputMethodService sets HexIme here through its base. Keep it for the themed resources below; delegating the
     * call onward would leave the service reading a theme object created before Settings › Theme changed. */
    override fun setTheme(resid: Int) {
        synchronized(this) { style = resid; builtTheme = null; builtThemeFor = null }
    }

    override fun getTheme(): Resources.Theme {
        val resources = resources
        synchronized(this) {
            if (builtTheme == null || builtThemeFor != resources) {
                builtTheme = resources.newTheme()
                if (style != 0) builtTheme?.applyStyle(style, true)
                builtThemeFor = resources
            }
            return builtTheme!!
        }
    }

    override fun getResources(): Resources {
        val base = super.getResources()
        val night = theme.uiMode ?: return base
        val config = Configuration(base.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        synchronized(this) {
            if (built == null || builtFor != config) {
                built = baseContext.createConfigurationContext(config).resources
                builtFor = config
            }
            return built!!
        }
    }
}
