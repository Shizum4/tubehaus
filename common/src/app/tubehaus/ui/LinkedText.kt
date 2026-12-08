package app.tubehaus.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import app.tubehaus.engine.TextLink
import app.tubehaus.engine.secondsOf

private val URL = Regex("""(https?://|www\.)[^\s<>"]+""")
private val TIME = Regex("""(\d{1,2}:)?\d{1,2}:\d{2}""")

private fun tags(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    var i = text.indexOf('#')
    while (i >= 0) {
        val before = text.getOrNull(i - 1)
        var end = i + 1
        while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
        if (end > i + 1 && (before == null || !(before.isLetterOrDigit() || before == '_' || before == '#' || before == '&'))) out += i until end
        i = text.indexOf('#', end.coerceAtLeast(i + 1))
    }
    return out
}

private fun times(text: String): List<MatchResult> = TIME.findAll(text).filter { m ->
    val before = text.getOrNull(m.range.first - 1)
    val after = text.getOrNull(m.range.last + 1)
    (before == null || !(before.isDigit() || before == ':' || before == '.')) && (after == null || !(after.isDigit() || after == ':'))
}.toList()

@Composable
fun LinkedText(
    text: String,
    app: AppState,
    modifier: Modifier = Modifier,
    links: List<TextLink> = emptyList(),
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = Int.MAX_VALUE,
    onTime: ((Int) -> Unit)? = null,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val color = MaterialTheme.colorScheme.primary
    val spans = ArrayList<Triple<Int, Int, () -> Unit>>()
    fun free(a: Int, b: Int) = spans.none { a < it.second && it.first < b }
    for (l in links) if (l.start < l.end && l.end <= text.length && free(l.start, l.end)) spans += Triple(l.start, l.end) { app.openLink(l.url) }
    for (m in URL.findAll(text)) {
        val s = m.value.trimEnd('.', ',', ')', ']', '!', '?', ';', ':', '"', '\'')
        if (free(m.range.first, m.range.first + s.length)) spans += Triple(m.range.first, m.range.first + s.length) { app.openLink(s) }
    }
    for (r in tags(text)) if (free(r.first, r.last + 1)) {
        val tag = text.substring(r.first, r.last + 1)
        spans += Triple(r.first, r.last + 1) { app.go(Screen.Search(tag)) }
    }
    if (onTime != null) for (m in times(text)) if (free(m.range.first, m.range.last + 1)) {
        val sec = secondsOf(m.value)
        spans += Triple(m.range.first, m.range.last + 1) { onTime(sec) }
    }
    val s = buildAnnotatedString {
        append(text)
        val look = TextLinkStyles(SpanStyle(color = color))
        for ((a, b, act) in spans) addLink(LinkAnnotation.Clickable("link", look) { act() }, a, b)
    }
    Text(s, modifier, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = onTextLayout)
}

@Composable
fun SelectableInSheet(app: AppState, content: @Composable () -> Unit) {
    if (app.platform.name == "ios") content()
    else androidx.compose.foundation.text.selection.SelectionContainer { content() }
}
