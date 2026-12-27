package cz.skigroup.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val HEADER_SOFT = Color(0xFFBBD6F5)

/** Modré záhlaví se zaoblenými spodními rohy. */
@Composable
fun BlueHeader(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF062344), Color(0xFF0B5CAD))))
        .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 18.dp),
    content = content,
)

/** Karta s volitelným oranžovým nadpisem. */
@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp), shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(14.dp)) {
            if (title != null) Text(title, Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
            content()
        }
    }

/** Řádek nastavení: text, vysvětlení a vpravo ovládací prvek nebo šipka. */
@Composable
fun SettingRow(text: String, sub: String = "", onClick: (() -> Unit)? = null, end: @Composable () -> Unit = {
    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
}) = Row(
    Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(text)
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    end()
}

/** Velké číslo s popiskem. */
@Composable
fun Number(value: String, label: String, modifier: Modifier = Modifier) = Column(modifier.padding(vertical = 6.dp)) {
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
