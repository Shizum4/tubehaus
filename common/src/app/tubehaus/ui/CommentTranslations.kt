package app.tubehaus.ui

import androidx.compose.runtime.mutableStateMapOf

private const val SAME_SCRIPT_SHARE = 0.5

fun needsNoTranslation(text: String, lang: String): Boolean {
    val own: ((Char) -> Boolean) = when (lang) {
        "ko" -> ::isHangul
        else -> return text.none { it.isLetter() }
    }
    var letters = 0
    var ownLetters = 0
    for (ch in text) {
        if (!ch.isLetter()) continue
        letters++
        if (own(ch)) ownLetters++
    }
    return letters == 0 || ownLetters >= letters * SAME_SCRIPT_SHARE
}

private fun isHangul(ch: Char) = ch in '가'..'힣' || ch in 'ᄀ'..'ᇿ' || ch in '㄰'..'㆏'

class CommentTranslations {
    private val texts = mutableStateMapOf<String, String>()
    private val shown = mutableStateMapOf<String, Boolean>()
    private val working = mutableStateMapOf<String, Boolean>()

    fun shownText(id: String): String? = texts[id]?.takeIf { shown[id] == true }

    fun busy(id: String): Boolean = working[id] == true

    suspend fun toggle(platform: Platform, id: String, text: String, target: String, say: (String) -> Unit) {
        if (busy(id)) return
        if (texts.containsKey(id)) {
            shown[id] = shown[id] != true
            return
        }
        working[id] = true
        val result = try {
            platform.translate(text, target)
        } finally {
            working.remove(id)
        }
        when (result) {
            is Translated.Text -> { texts[id] = result.text; shown[id] = true }
            Translated.SameLanguage -> say(tr("This comment is in your language already"))
            Translated.NeedsDownload -> say(tr("Add this language in System Settings → General → Language & Region → Translation Languages"))
            Translated.Failed -> say(tr("Couldn't translate this comment"))
        }
    }
}
