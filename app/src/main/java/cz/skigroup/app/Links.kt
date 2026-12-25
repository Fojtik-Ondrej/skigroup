package cz.skigroup.app

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.graphics.Color

private val LINK = Regex(
    "(?i)(https?://\\S+|www\\.\\S+|(?<![\\w@.])[a-z0-9-]+(\\.[a-z0-9-]+)*\\.(cz|sk|pl|com|net|org|eu|at|de|it|ch|info)(?![\\w.-]*\\w)(/\\S*)?)")

/** Z adres v textu udělá odkazy, které se otevřou ve výchozí aplikaci. */
fun linked(text: String, color: Color): AnnotatedString = buildAnnotatedString {
    var at = 0
    LINK.findAll(text).forEach { m ->
        val shown = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')')
        append(text.substring(at, m.range.first))
        val url = if (shown.startsWith("http", true)) shown else "https://$shown"
        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)))) {
            append(shown)
        }
        at = m.range.first + shown.length
    }
    append(text.substring(at))
}
