package cz.skigroup.app

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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
    var height by remember { mutableIntStateOf(0) }
    Box(modifier.onSizeChanged { height = it.height }) {
        Surface(Modifier.fillMaxWidth().height(56.dp).clickable { if (code.isEmpty()) addGroup() else menu = true },
            shape = RoundedCornerShape(18.dp), color = if (onHeader) Color(0x66062344) else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (onHeader) Color.White else MaterialTheme.colorScheme.onSurface,
            border = if (onHeader) BorderStroke(1.dp, Color(0x55FFFFFF)) else null, shadowElevation = if (onHeader) 0.dp else 2.dp) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (code.isNotEmpty()) { Dot(Color(Group.color(code)), 14); Spacer(Modifier.width(8.dp)) }
                Text(if (code.isEmpty()) "Přidat skupinu" else Group.active.title, Modifier.weight(1f),
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (Group.codes.any { it != code && Group.unread(it) > 0 }) Dot()
                if (code.isNotEmpty()) Caret(menu)
            }
        }
        GroupMenu(menu, height, { menu = false }, addGroup)
    }
}

/** Vyskakovací okno se skupinami: vyroste od tlačítka a řádky přijedou postupně. */
@Composable
private fun GroupMenu(open: Boolean, below: Int, close: () -> Unit, addGroup: () -> Unit) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = open
    // Okno zůstane, dokud nedoběhne i zavírací animace.
    if (!state.currentState && !state.targetState) return
    val transition = updateTransition(state, "skupiny")
    val shown by transition.animateFloat(
        transitionSpec = {
            if (targetState) spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow) else tween(130)
        }, label = "okno") { if (it) 1f else 0f }
    val edge = with(LocalDensity.current) { 12.dp.roundToPx() }
    val code = Group.code.value

    @Composable
    fun Modifier.slide(order: Int): Modifier {
        val t by transition.animateFloat(
            transitionSpec = { if (targetState) tween(220, delayMillis = 60 + order * 45) else tween(90) },
            label = "řádek") { if (it) 1f else 0f }
        return graphicsLayer { alpha = t; translationY = (1f - t) * -14.dp.toPx() }
    }

    // Okraj kolem karty dává místo stínu, o něj se okno posune zpátky.
    Popup(offset = IntOffset(-edge, below - edge / 3), onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        Surface(
            Modifier.padding(12.dp).width(288.dp).graphicsLayer {
                alpha = shown.coerceIn(0f, 1f)
                scaleX = 0.82f + 0.18f * shown
                scaleY = 0.6f + 0.4f * shown
                transformOrigin = TransformOrigin(0.15f, 0f)
            },
            shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column {
                Text("Tvoje skupiny", Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xFF062344), Color(0xFF0B5CAD))))
                    .padding(horizontal = 18.dp, vertical = 12.dp), color = Color.White, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium)
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Group.codes.forEachIndexed { i, c ->
                        val chosen = c == code
                        Row(Modifier.slide(i).padding(vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable { Group.select(c); close() }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            val title = Group.feeds[c]?.title.orEmpty()
                            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(Group.color(c))), Alignment.Center) {
                                Text(title.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Black)
                            }
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                val text = if (chosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                Text(title, color = text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(members(Group.feeds[c]?.members?.value?.size ?: 0), color = text.copy(alpha = 0.7f),
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            val unread = Group.unread(c)
                            if (unread > 0) Badge { Text("$unread") }
                            else if (chosen) Text("✓", color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Black)
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.slide(Group.codes.size).fillMaxWidth().clickable { close(); addGroup() }
                    .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).border(1.5.dp, MaterialTheme.colorScheme.secondary, CircleShape), Alignment.Center) {
                        Text("+", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleLarge)
                    }
                    Text("Přidat skupinu", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Šipka přepínače se při otevření otočí. */
@Composable
private fun Caret(open: Boolean, color: Color = Color.Unspecified) {
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "šipka")
    Text("▾", Modifier.padding(start = 8.dp).graphicsLayer { rotationZ = turn }, color = color)
}

/** Záhlaví záložky Skupina: přepínač skupin, kód, pozvánka a nastavení. */
@Composable
fun GroupHeader(addGroup: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    val code = Group.code.value
    var height by remember { mutableIntStateOf(0) }
    BlueHeader {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).onSizeChanged { height = it.height }) {
                Column(Modifier.fillMaxWidth().clickable { menu = true }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(Color(Group.color(code)), 14)
                        Text(Group.active.title, Modifier.padding(start = 8.dp).weight(1f, false), color = Color.White,
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Caret(menu, Color.White)
                        if (Group.codes.any { it != code && Group.unread(it) > 0 }) Box(Modifier.padding(start = 6.dp)) { Dot() }
                    }
                    Text("${members(Group.members.value.size)}  •  kód $code", style = MaterialTheme.typography.bodySmall, color = HEADER_SOFT)
                }
                GroupMenu(menu, height, { menu = false }, addGroup)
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
