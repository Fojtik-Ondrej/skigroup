package cz.skigroup.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Dot(color: Color = Color(0xFFE5233D), size: Int = 10) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color))
}

/** Rozbalovací přepínač skupin. */
@Composable
fun GroupSwitcher(modifier: Modifier = Modifier, onHeader: Boolean = false, addGroup: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val code = Group.code.value
    Box(modifier) {
        Surface(Modifier.fillMaxWidth().height(56.dp).clickable { if (code.isEmpty()) addGroup() else menu = true },
            shape = RoundedCornerShape(18.dp), color = if (onHeader) Color(0x66062344) else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (onHeader) Color.White else MaterialTheme.colorScheme.onSurface,
            border = if (onHeader) BorderStroke(1.dp, Color(0x55FFFFFF)) else null, shadowElevation = if (onHeader) 0.dp else 2.dp) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (code.isNotEmpty()) { Dot(Color(Group.color(code)), 14); Spacer(Modifier.width(8.dp)) }
                Text(if (code.isEmpty()) "Přidat skupinu" else Group.active.title, Modifier.weight(1f),
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (Group.codes.any { it != code && Group.unread(it) > 0 }) Dot()
                if (code.isNotEmpty()) Text("  ▾")
            }
        }
        GroupMenu(menu, { menu = false }, addGroup)
    }
}

@Composable
private fun GroupMenu(open: Boolean, close: () -> Unit, addGroup: () -> Unit) {
    val code = Group.code.value
    DropdownMenu(open, close) {
        Group.codes.forEach { c ->
            DropdownMenuItem(
                leadingIcon = { Dot(Color(Group.color(c)), 14) },
                text = { Text(Group.feeds[c]?.title.orEmpty(), fontWeight = if (c == code) FontWeight.Bold else FontWeight.Normal) },
                trailingIcon = { Group.unread(c).let { if (it > 0) Badge { Text("$it") } } },
                onClick = { Group.select(c); close() },
            )
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text("+ Přidat skupinu") }, onClick = { close(); addGroup() })
    }
}

/** Záhlaví záložky Skupina: přepínač skupin, kód, pozvánka a nastavení. */
@Composable
fun GroupHeader(addGroup: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    val code = Group.code.value
    BlueHeader {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxWidth().clickable { menu = true }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(Color(Group.color(code)), 14)
                        Text(Group.active.title + " ▾", Modifier.padding(start = 8.dp).weight(1f, false), color = Color.White,
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        if (Group.codes.any { it != code && Group.unread(it) > 0 }) Box(Modifier.padding(start = 6.dp)) { Dot() }
                    }
                    Text("${members(Group.members.value.size)}  •  kód $code", style = MaterialTheme.typography.bodySmall, color = HEADER_SOFT)
                }
                GroupMenu(menu, { menu = false }, addGroup)
            }
            val white = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
            OutlinedButton(onClick = { shareText(context, "Přidej se do mé skupiny ${Group.active.title} v aplikaci Skigroup. Kód: $code\nhttps://github.com/Fojtik-Ondrej/skigroup/releases/latest") },
                colors = white) { Text("Pozvat") }
            OutlinedButton(onClick = { settings = true }, colors = white, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("⚙") }
        }
    }
    if (settings) GroupSettingsDialog { settings = false }
}

/** SOS se odešle až po dvou vteřinách držení, aby se nespustilo v kapse. */
@Composable
fun HoldSos(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var sent by remember { mutableStateOf(false) }
    LaunchedEffect(sent) { if (sent) { delay(4000); sent = false } }
    Box(modifier.height(56.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFFC4162F)).pointerInput(Unit) {
        detectTapGestures(onPress = {
            val job = scope.launch {
                for (i in 1..40) { progress = i / 40f; delay(50) }
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                sendSos(context)
                sent = true
            }
            tryAwaitRelease()
            job.cancel()
            progress = 0f
        })
    }) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Color(0x66000000)))
        Text(if (sent) "SOS odesláno" else if (progress > 0.5f) "SOS (1s)" else if (progress > 0) "SOS (2s)" else "SOS  (podrž)", Modifier.align(Alignment.Center),
            color = Color.White, fontWeight = FontWeight.Black)
    }
}

@Composable
fun AddGroupDialog(close: () -> Unit) {
    var nick by remember { mutableStateOf(Group.nick) }
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val round = RoundedCornerShape(28.dp)
    fun finish(error: String?) { if (error == null) close() else message = error }
    AlertDialog(
        onDismissRequest = close, title = { Text("Přidat skupinu") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(nick, { nick = it }, label = { Text("Tvoje přezdívka") }, singleLine = true, shape = round)
                Text("Nová skupina", fontWeight = FontWeight.Bold)
                OutlinedTextField(name, { name = it }, label = { Text("Název skupiny") }, singleLine = true, shape = round)
                Button(enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                    onClick = { message = "Zakládám…"; Group.join(nick, Group.newCode(), true, name, ::finish) }) { Text("Vytvořit skupinu") }
                Text("Skupina od kamaráda", fontWeight = FontWeight.Bold)
                OutlinedTextField(code, { code = it.uppercase().take(6) }, label = { Text("Kód skupiny") }, singleLine = true, shape = round)
                OutlinedButton(enabled = code.length == 6, modifier = Modifier.fillMaxWidth(),
                    onClick = { message = "Připojuji…"; Group.join(nick, code, false, done = ::finish) }) { Text("Připojit se") }
                Text(message)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Zavřít") } },
    )
}

@Composable
fun GroupSettingsDialog(close: () -> Unit) {
    val code = Group.code.value
    var name by remember { mutableStateOf(Group.active.name.value) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Název a barva") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Název (uvidí všichni)") }, singleLine = true)
                Text("Barva (jen v tvém telefonu)")
                GROUP_COLORS.indices.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { i ->
                            val chosen = Group.color(code) == GROUP_COLORS[i]
                            Box(Modifier.size(40.dp).clip(CircleShape).background(Color(GROUP_COLORS[i]))
                                .border(if (chosen) 4.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable { Group.setColor(code, i) })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Group.rename(code, name); close() }) { Text("Uložit") } },
    )
}
