package stream.shelfplay.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** User preferences, observable from Compose. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var preferredService by pref("preferredService", MusicService.Spotify.name,
        get = { runCatching { MusicService.valueOf(it) }.getOrDefault(MusicService.Spotify) }, set = { it.name })
    /** False until the user has picked a service; the picker is shown first. */
    var serviceChosen by boolPref("serviceChosen", false)
    var familyCode by stringPref("familyCode", "")
    var autoCapture by boolPref("autoCapture", true)
    /** Spotify's development mode allows only a few invited accounts, so connecting is hidden behind the worker's ADMIN_CODE. */
    var spotifyUnlocked by boolPref("spotifyUnlocked", false)

    /** Opt-in: send the cover photo to Gemini when on-device reading isn't confident. Off by default. */
    var cloudCovers by boolPref("cloudCovers", false)
    /** The user's own Gemini API key (free from Google AI Studio). Stays on this device. */
    var geminiKey by stringPref("geminiKey", "")
    /** Worker ADMIN_CODE, entered via the 5-tap gesture; lets the worker's own Gemini key read covers. */
    var adminCode by stringPref("adminCode", "")

    private fun stringPref(key: String, default: String) = pref(key, default, { it }, { it })

    private fun boolPref(key: String, default: Boolean): Delegate<Boolean> {
        val state = mutableStateOf(prefs.getBoolean(key, default))
        return Delegate({ state.value }, { state.value = it; prefs.edit().putBoolean(key, it).apply() })
    }

    private fun <T> pref(key: String, default: String, get: (String) -> T, set: (T) -> String): Delegate<T> {
        val state = mutableStateOf(get(prefs.getString(key, default) ?: default))
        return Delegate({ state.value }, { state.value = it; prefs.edit().putString(key, set(it)).apply() })
    }

    class Delegate<T>(private val read: () -> T, private val write: (T) -> Unit) {
        operator fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): T = read()
        operator fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: T) = write(value)
    }
}
