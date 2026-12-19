package app.thehro

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** The app's own language (English, Hindi, Tamil), separate from the phone's. */
object Lang {
    val codes = listOf("en", "hi", "ta")
    private const val PREFS = "thehro_lang"

    fun set(activity: Activity, code: String) {
        // Android 13+ keeps per-app languages itself (also shown in system Settings) and recreates the activity.
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(code)
        } else {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lang", code).commit()
            activity.recreate()
        }
    }

    /** Android 10–12 have no per-app languages: each activity applies the saved one here. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val code = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lang", null) ?: return base
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale(code)) }
        return base.createConfigurationContext(config)
    }
}
