package dev.skyfall.portal.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.edit

internal enum class SpeechLocale(val tag: String, val label: String) {
    US("en-US", "English (United States)"),
    INDIA("en-IN", "English (India)"),
    TELUGU("te-IN", "Telugu (experimental)"),
}

internal data class SpeechPreferences(
    val locale: SpeechLocale = SpeechLocale.US,
    val onDeviceOnly: Boolean = false,
    val readAlias: String = "",
    val textAlias: String = "",
    val helpAlias: String = "",
) {
    private fun aliases() = listOf(readAlias to "read screen", textAlias to "read text", helpAlias to "help")
    fun expandAlias(raw: String): String {
        val key = aliasKey(raw)
        return aliases().firstOrNull { (alias, _) -> alias.isNotBlank() && aliasKey(alias) == key }?.second ?: raw
    }

    fun validate() {
        val phrases = aliases().filter { it.first.isNotBlank() }
        require(phrases.map { aliasKey(it.first) }.distinct().size == phrases.size) {
            "Use a different phrase for each shortcut."
        }
        for ((phrase, target) in phrases) {
            val key = aliasKey(phrase)
            val standard = Step.local(key) != null || key in reserved || RecoveryCheck.caseFor(key) != null || isWakePhrase(key)
            require(key.length in 2..48 && key.any(Char::isLetter) && !key.startsWith("skyfall ") &&
                (!standard || key == target)) {
                "Use a short, distinct phrase that is not already a Skyfall command."
            }
        }
    }

    fun save(context: Context) {
        validate()
        Profile.prefs(context).edit {
            putString("speechLocale", locale.tag)
            putBoolean("speechOnDeviceOnly", onDeviceOnly)
            putString("speechReadAlias", readAlias)
            putString("speechTextAlias", textAlias)
            putString("speechHelpAlias", helpAlias)
        }
    }

    fun canStart(context: Context): Boolean = if (onDeviceOnly) {
        Build.VERSION.SDK_INT >= 33 &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
    } else SpeechRecognizer.isRecognitionAvailable(context)

    fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.tag)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    fun installedExactly(installed: List<String>): Boolean =
        installed.any { it.replace('_', '-').equals(locale.tag, ignoreCase = true) }

    fun unavailableMessage(): String = if (onDeviceOnly) {
        "On-device recognition requires Android 13 or later and a compatible speech service. No audio was recorded."
    } else "Install or enable an Android speech recognition service."

    companion object {
        private val whitespace = Regex("\\s+")
        private val reserved = setOf("help", "repeat", "cancel", "never mind", "stop", "stop listening",
            "exit", "stop skyfall", "mute", "toggle mic", "pause", "standby", "go to sleep", "move", "keyboard",
            "confirm", "confirm action", "check recovery", "practice recovery", "i needed help",
            "report recovery no touch", "report recovery needed help", "no touch used", "i used help",
            "what can i do here", "recover draft", "read draft", "save this for later", "forget draft",
            "order food", "stock quote")

        private fun aliasKey(text: String) = normalize(text).trim().replace(whitespace, " ")

        fun load(context: Context): SpeechPreferences {
            val p = Profile.prefs(context)
            return SpeechPreferences(
                locale = SpeechLocale.entries.firstOrNull { it.tag == p.getString("speechLocale", "") } ?: SpeechLocale.US,
                onDeviceOnly = p.getBoolean("speechOnDeviceOnly", false),
                readAlias = p.getString("speechReadAlias", "").orEmpty(),
                textAlias = p.getString("speechTextAlias", "").orEmpty(),
                helpAlias = p.getString("speechHelpAlias", "").orEmpty(),
            )
        }
    }
}
