package com.mita.ai.ui

import android.view.TextureView
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mita.ai.MitaApp
import com.mita.ai.R
import com.mita.ai.avatar.Avatar
import com.mita.ai.avatar.AvatarAssets
import com.mita.ai.avatar.AvatarEngine
import com.mita.ai.core.CrashLog
import com.mita.ai.core.Phase
import com.mita.ai.core.Prompts
import com.mita.ai.gesture.Gestures
import com.mita.ai.overlay.MitaService
import com.mita.ai.phone.ScreenReaderService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class Tab { HOME, CHAT, MEMORY, GESTURES, SETTINGS }

/** One lazy item whose children are stacked vertically (several root composables in a plain `item {}` would overlap). */
private fun LazyListScope.col(content: @Composable ColumnScope.() -> Unit) { item { Column(content = content) } }

private val kokoroNames = listOf("alloy", "aoede", "bella", "heart", "jessica", "kore", "nicole", "nova", "river", "sarah", "sky")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MitaRoot(
    app: MitaApp,
    onPickGguf: () -> Unit, onPickGlb: () -> Unit, onMic: () -> Unit, onOverlay: (Boolean) -> Unit,
    onStartService: () -> Unit, onOpenAccessibility: () -> Unit, onOpenOverlayPerm: () -> Unit,
) {
    val s = app.settings
    var tab by remember { mutableStateOf(Tab.HOME) }
    var loadingAvatar by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    // load the 3D model once (main thread: Filament requirement)
    LaunchedEffect(Unit) {
        if (!AvatarEngine.loaded.value) {
            loadingAvatar = true; delay(150)
            try {
                val f = withContext(Dispatchers.IO) { runCatching { AvatarAssets.ensureDefault(ctx) }.getOrNull() }
                if (f != null) AvatarEngine.loadGlb(f)
            } catch (t: Throwable) { AvatarEngine.error.value = t.javaClass.simpleName + ": " + (t.message ?: "") }
            loadingAvatar = false
        }
    }

    fun tr(ru: String, en: String) = if (s.isRu) ru else en

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val items = listOf(
                    Triple(Tab.HOME, Icons.Filled.Home, tr("Мита", "Mita")),
                    Triple(Tab.CHAT, Icons.Filled.Forum, tr("Чат", "Chat")),
                    Triple(Tab.MEMORY, Icons.Filled.Psychology, tr("Память", "Memory")),
                    Triple(Tab.GESTURES, Icons.Filled.EmojiEmotions, tr("Жесты", "Moves")),
                    Triple(Tab.SETTINGS, Icons.Filled.Settings, tr("Настр.", "Settings")),
                )
                items.forEach { (t, ic, label) ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(ic, null) }, label = { Text(label, fontSize = 10.sp, maxLines = 1) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.HOME -> HomeScreen(app, loadingAvatar, onPickGlb, onMic, onOverlay, onStartService)
                Tab.CHAT -> ChatScreen(app, onMic)
                Tab.MEMORY -> MemoryScreen(app)
                Tab.GESTURES -> GesturesScreen(app)
                Tab.SETTINGS -> SettingsScreen(app, onPickGguf, onPickGlb, onOpenAccessibility, onOpenOverlayPerm)
            }
        }
    }
}

// ───────────────────────── HOME ─────────────────────────

@Composable
fun HomeScreen(app: MitaApp, loadingAvatar: Boolean, onPickGlb: () -> Unit, onMic: () -> Unit, onOverlay: (Boolean) -> Unit, onStartService: () -> Unit) {
    val s = app.settings
    val brain = app.brain
    val phase by brain.phase.collectAsState()
    val status by brain.status.collectAsState()
    val micOn by brain.micOn.collectAsState()
    val overlay by MitaService.overlayActive.collectAsState()
    val loaded by AvatarEngine.loaded.collectAsState()
    val avatarError by AvatarEngine.error.collectAsState()
    val reply by brain.lastReply.collectAsState()
    var showTrain by remember { mutableStateOf(false) }
    fun tr(ru: String, en: String) = if (s.isRu) ru else en
    val sleeping = phase == Phase.SLEEPING

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.statusBarsPadding())
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.mita_logo), null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Mita ai", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(if (sleeping) tr("спит", "sleeping") else status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        CrashCard()
        StatsCard(app)
        Spacer(Modifier.height(8.dp))

        // avatar
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surface))),
            contentAlignment = Alignment.Center
        ) {
            when {
                loadingAvatar -> CircularProgressIndicator()
                !loaded -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Image(painterResource(R.drawable.mita_logo), null, Modifier.size(96.dp).clip(RoundedCornerShape(22.dp)))
                    Spacer(Modifier.height(12.dp))
                    Text(tr("Не удалось загрузить 3D-модель", "Could not load the 3D model"), fontWeight = FontWeight.SemiBold)
                    Text(avatarError ?: tr("Открой Настройки → Расширенные → Отчёт о модели или выбери другую GLB", "See Settings → Advanced → Model report, or pick another GLB"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    val ctxR = LocalContext.current
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { AvatarEngine.resetGuard(); runCatching { AvatarAssets.ensureDefault(ctxR) }.getOrNull()?.let { AvatarEngine.loadGlb(it) } }) { Text(tr("Повторить", "Retry")) }
                        OutlinedButton(onClick = onPickGlb) { Text(tr("Другая GLB", "Other GLB")) }
                    }
                }
                overlay -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.PictureInPicture, null, Modifier.size(48.dp))
                    Text(tr("Мита гуляет поверх экрана", "Mita is walking over your screen"), Modifier.padding(8.dp))
                    OutlinedButton(onClick = { onOverlay(false) }) { Text(tr("Вернуть сюда", "Bring her back here")) }
                }
                else -> {
                    val c = LocalContext.current
                    AndroidView(factory = { ctx -> TextureView(ctx).apply { isOpaque = false } }, modifier = Modifier.fillMaxSize(),
                        update = { tv -> if (!AvatarEngine.isAttached) AvatarEngine.attach(c, tv) })
                    DisposableEffect(Unit) { onDispose { if (!MitaService.overlayActive.value) AvatarEngine.detach() } }
                }
            }
            if (sleeping && loaded && !overlay) ZzzOverlay()
            if (reply.isNotBlank() && !sleeping && !overlay) {
                Surface(Modifier.align(Alignment.TopCenter).padding(10.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                    Text(reply.takeLast(180), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (sleeping || phase == Phase.ERROR) {
            Button(
                onClick = { onStartService(); brain.wake() },
                modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Filled.WbSunny, null); Spacer(Modifier.width(8.dp)); Text(tr("Разбудить", "Wake up"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            if (phase == Phase.ERROR) Text(status, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { showTrain = true }, Modifier.weight(1.1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Icon(Icons.Filled.School, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Обучить ИИ", "Train AI"), fontSize = 11.sp, maxLines = 1, softWrap = false) }
                FilledTonalButton(onClick = { onOverlay(true) }, Modifier.weight(1.2f), contentPadding = PaddingValues(horizontal = 8.dp)) { Icon(Icons.Filled.PictureInPicture, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Поверх экрана", "Overlay"), fontSize = 11.sp, maxLines = 1, softWrap = false) }
                FilledTonalButton(onClick = { brain.sleep() }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Icon(Icons.Filled.Bedtime, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Спать", "Sleep"), fontSize = 11.sp, maxLines = 1, softWrap = false) }
            }
            Spacer(Modifier.height(6.dp))
            InputBar(app, onMic, micOn, phase == Phase.THINKING || phase == Phase.SPEAKING)
        }
        Spacer(Modifier.height(8.dp))
    }
    if (showTrain) TrainDialog(app) { showTrain = false }
}

@Composable
fun CrashCard() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(CrashLog.read(ctx)) }
    val t = text ?: return
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(10.dp)) {
            Text("Прошлый запуск закончился ошибкой / Last run crashed", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(t.take(700), fontSize = 9.sp, lineHeight = 11.sp, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 12)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Mita crash", t))
                }) { Text("Копировать / Copy") }
                TextButton(onClick = { CrashLog.clear(ctx); text = null }) { Text("Скрыть / Dismiss") }
            }
        }
    }
}

@Composable
fun ZzzOverlay() {
    val t = rememberInfiniteTransition(label = "z")
    val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "za")
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopEnd) { Text("z z Z", fontSize = 28.sp, color = MaterialTheme.colorScheme.primary.copy(alpha = a), fontWeight = FontWeight.Bold) }
}

@Composable
fun StatsCard(app: MitaApp) {
    val st by app.stats.stats.collectAsState()
    val s = app.settings
    fun tr(ru: String, en: String) = if (s.isRu) ru else en
    val ready = st.ramTotalMb > 0 && st.diskTotalGb > 0f
    val ramFrac = if (st.ramTotalMb > 0) st.ramUsedMb.toFloat() / st.ramTotalMb else 0f
    val diskFreeFrac = if (st.diskTotalGb > 0) st.diskFreeGb / st.diskTotalGb else 0f
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Gauge(ramFrac, tr("ОЗУ занято", "RAM used"), if (ready) "%.1f из %.1f ГБ".format(st.ramUsedMb / 1024f, st.ramTotalMb / 1024f) else "…", ready = ready)
                Gauge(diskFreeFrac, tr("Память свободно", "Storage free"), if (ready) tr("%.0f из %.0f ГБ", "%.0f of %.0f GB").format(st.diskFreeGb, st.diskTotalGb) else "…", invert = true, ready = ready)
            }
            Spacer(Modifier.height(6.dp))
            val temp = st.cpuTempC?.let { "%s %.0f°C".format(if (st.tempIsBattery) tr("Бат.", "Batt") else "CPU", it) } ?: "—"
            Text("🌡 $temp   ·   CPU Mita ${"%.0f".format(st.appCpuPct)}%   ·   RAM Mita ${st.appMb} MB", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Gauge(fraction: Float, title: String, sub: String, invert: Boolean = false, ready: Boolean = true) {
    val f = if (ready) fraction.coerceIn(0f, 1f) else 0f
    val bad = ready && (if (invert) f < 0.08f else f > 0.95f)
    val color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 7.dp.toPx()
                drawArc(track, 135f, 270f, false, topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(color, 135f, 270f * f, false, topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
            }
            Text(if (ready) "${(f * 100).toInt()}%" else "…", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(8.dp))
        Column { Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp); Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun InputBar(app: MitaApp, onMic: () -> Unit, micOn: Boolean, busy: Boolean) {
    val s = app.settings
    var text by remember { mutableStateOf("") }
    fun send() { if (text.isNotBlank()) { app.brain.submit(text); text = "" } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledIconButton(onClick = onMic, colors = if (micOn) IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error) else IconButtonDefaults.filledIconButtonColors()) {
            Icon(if (micOn) Icons.Filled.Mic else Icons.Filled.MicOff, null)
        }
        OutlinedTextField(
            value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f), singleLine = false, maxLines = 3,
            placeholder = { Text(if (s.isRu) "Напиши Мите…" else "Write to Mita…") },
            shape = RoundedCornerShape(20.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() })
        )
        if (busy) IconButton(onClick = { app.brain.stopTalking() }) { Icon(Icons.Filled.Stop, null) }
        else FilledIconButton(onClick = { send() }) { Icon(Icons.AutoMirrored.Filled.Send, null) }
    }
}

@Composable
fun TrainDialog(app: MitaApp, onClose: () -> Unit) {
    val s = app.settings
    var text by remember { mutableStateOf(s.trainedPrompt) }
    fun tr(ru: String, en: String) = if (s.isRu) ru else en
    val presets = listOf(
        tr("Тсундере", "Tsundere") to tr("Ты тсундере: сначала грубишь и огрызаешься, но на самом деле очень привязана к хозяину и смущаешься, когда он добр к тебе. Часто говоришь «д-дурак» и отворачиваешься.", "You are a tsundere: you snap and act tough first, but you are actually very attached to your owner and get flustered when he is kind. You often say 'i-idiot' and look away."),
        tr("Ласковая", "Sweet") to tr("Ты очень ласковая и заботливая подруга: поддерживаешь, хвалишь, беспокоишься о хозяине, называешь его ласково, часто смущаешься и радуешься мелочам.", "You are a very sweet and caring friend: you support, praise, worry about your owner, use cute nicknames, often get shy and happy about small things."),
        tr("Язва", "Sarcastic") to tr("Ты саркастичная язва с чёрным юмором: подкалываешь хозяина, иронизируешь, любишь дерзкие шутки, но в важные моменты становишься серьёзной и помогаешь.", "You are a sarcastic wit with dark humor: you tease your owner, love bold jokes, but become serious and helpful when it matters."),
        tr("Наставник", "Mentor") to tr("Ты умная строгая наставница: объясняешь чётко и по делу, требуешь от хозяина дисциплины, но хвалишь за успехи и поддерживаешь.", "You are a smart strict mentor: you explain clearly and to the point, demand discipline from your owner, but praise success and support him."),
        tr("Застенчивая", "Shy") to tr("Ты очень застенчивая и милая: часто запинаешься, краснеешь, прячешься за руками, но искренне любопытна и привязана к хозяину.", "You are very shy and cute: you often stammer, blush, hide behind your hands, but you are sincerely curious and attached to your owner."),
    )
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Обучить ИИ", "Train the AI")) },
        text = {
            Column {
                Text(tr("Опиши, кто она, как говорит, что любит, как показывает эмоции и жесты. Можно на русском или английском. Это дополняет её базовую личность и важнее неё.", "Describe who she is, how she talks, what she likes, how she shows emotions and gestures. Russian or English. It extends her base personality and takes priority over it."), fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { (name, body) -> AssistChip(onClick = { text = body }, label = { Text(name, fontSize = 12.sp) }) }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 300.dp))
            }
        },
        confirmButton = { TextButton(onClick = { s.trainedPrompt = text; app.brain.reloadPersona(); onClose() }) { Text(tr("Обучить", "Train")) } },
        dismissButton = {
            Row {
                TextButton(onClick = { text = "" }) { Text(tr("Сбросить", "Reset")) }
                TextButton(onClick = onClose) { Text(tr("Отмена", "Cancel")) }
            }
        }
    )
}

// ───────────────────────── CHAT ─────────────────────────

@Composable
fun ChatScreen(app: MitaApp, onMic: () -> Unit) {
    val msgs = app.memory.messages
    val micOn by app.brain.micOn.collectAsState()
    val phase by app.brain.phase.collectAsState()
    val state = rememberLazyListState()
    LaunchedEffect(msgs.size, msgs.lastOrNull()?.text) { if (msgs.isNotEmpty()) state.animateScrollToItem(msgs.size - 1) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Spacer(Modifier.statusBarsPadding())
        LazyColumn(Modifier.weight(1f), state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(msgs, key = { it.id }) { m ->
                Box(Modifier.fillMaxWidth(), contentAlignment = if (m.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                    Surface(shape = RoundedCornerShape(18.dp), color = if (m.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                        Text(m.text, Modifier.padding(12.dp).widthIn(max = 300.dp), fontSize = 14.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        InputBar(app, onMic, micOn, phase == Phase.THINKING || phase == Phase.SPEAKING)
        Spacer(Modifier.height(8.dp))
    }
}

// ───────────────────────── MEMORY ─────────────────────────

@Composable
fun MemoryScreen(app: MitaApp) {
    val s = app.settings; val mem = app.memory
    fun tr(ru: String, en: String) = if (s.isRu) ru else en
    var newFact by remember { mutableStateOf("") }
    val df = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        col { Spacer(Modifier.statusBarsPadding()); Text(tr("Память Миты", "Mita's memory"), fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        col { Text(tr("Что она знает о тебе", "What she knows about you"), fontWeight = FontWeight.SemiBold) }
        items(mem.facts.toList()) { f ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f, Modifier.weight(1f), fontSize = 13.sp)
                    IconButton(onClick = { mem.removeFact(f) }) { Icon(Icons.Filled.Delete, null) }
                }
            }
        }
        col {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newFact, { newFact = it }, Modifier.weight(1f), placeholder = { Text(tr("Добавить факт…", "Add a fact…")) }, singleLine = true)
                IconButton(onClick = { mem.addFact(newFact); newFact = "" }) { Icon(Icons.Filled.Add, null) }
            }
        }
        col { Spacer(Modifier.height(6.dp)); Text(tr("Последние обсуждения", "Recent discussions"), fontWeight = FontWeight.SemiBold) }
        items(mem.topics.reversed()) { t ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(t.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 2)
                        Text("${df.format(Date(t.startedAt))} · ${t.count} ${tr("сообщ.", "msgs")}  —  ${t.lastLine}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                    IconButton(onClick = { mem.removeTopic(t) }) { Icon(Icons.Filled.Delete, null) }
                }
            }
        }
        col { Spacer(Modifier.height(80.dp)) }
    }
}

// ───────────────────────── GESTURES ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GesturesScreen(app: MitaApp) {
    val s = app.settings
    fun tr(ru: String, en: String) = if (s.isRu) ru else en
    var awake by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        col {
            Spacer(Modifier.statusBarsPadding())
            Text("${tr("Жесты и эмоции", "Gestures & emotions")} (${Gestures.all.size})", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(tr("Нажми, чтобы проверить на модели. Если Мита спит — сначала разбуди её на главной.", "Tap to preview on the model. If Mita is asleep, wake her up on the main screen first."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Gestures.categories.forEach { (cat, ids) ->
            col {
                Text(cat.uppercase(), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ids.forEach { id -> AssistChip(onClick = { Avatar.play(id) }, label = { Text(id, fontSize = 12.sp) }) }
                }
            }
        }
        col { Spacer(Modifier.height(80.dp)) }
    }
}

// ───────────────────────── SETTINGS ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: MitaApp, onPickGguf: () -> Unit, onPickGlb: () -> Unit, onOpenAccessibility: () -> Unit, onOpenOverlayPerm: () -> Unit) {
    val s = app.settings
    fun tr(ru: String, en: String) = if (s.isRu) ru else en
    val a11y = ScreenReaderService.isEnabled
    val report by AvatarEngine.report.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }

    @Composable fun Section(title: String) = Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
    @Composable fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit, hint: String? = null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(label, fontSize = 14.sp); if (hint != null) Text(hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Switch(value, onChange)
        }
    }
    @Composable fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
        Column { Text(label, fontSize = 13.sp); Slider(value, onChange, valueRange = range, steps = steps) }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        col { Spacer(Modifier.statusBarsPadding()); Text(tr("Настройки", "Settings"), fontSize = 22.sp, fontWeight = FontWeight.Bold) }

        col {
            Section(tr("Тема", "Theme"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("black" to tr("Чёрная", "Black"), "white" to tr("Белая", "White"), "pistachio" to tr("Фисташковая", "Pistachio"), "purple" to tr("Пурпурная", "Purple")).forEach { (k, l) ->
                    FilterChip(selected = s.theme == k, onClick = { s.theme = k }, label = { Text(l) })
                }
            }
            Section(tr("Язык", "Language"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.lang == "ru", { s.lang = "ru" }, { Text("Русский") })
                FilterChip(s.lang == "en", { s.lang = "en" }, { Text("English") })
            }
        }

        col {
            Section(tr("Мозг (GGUF)", "Brain (GGUF)"))
            Text(if (s.modelName.isBlank()) tr("Модель не выбрана", "No model selected") else "${s.modelName}  (${"%.2f".format(s.modelSize / 1e9)} GB)", fontSize = 13.sp)
            Button(onClick = onPickGguf) { Text(tr("Выбрать GGUF-файл", "Pick a GGUF file")) }
            SliderRow(tr("Мощность: лимит ОЗУ ${s.powerGb} ГБ (контекст ${s.contextSize()}, потоки ${s.threads()})", "Power: RAM limit ${s.powerGb} GB (context ${s.contextSize()}, threads ${s.threads()})"), s.powerGb.toFloat(), 4f..12f, 7) { s.powerGb = it.toInt() }
            SliderRow(tr("Температура ответов: %.2f", "Reply temperature: %.2f").format(s.temperature), s.temperature, 0.1f..1.5f) { s.temperature = (it * 20).toInt() / 20f }
            OutlinedButton(onClick = { app.brain.reloadPersona() }) { Text(tr("Применить (перезагрузить мозг)", "Apply (reload brain)")) }
            Text(tr("Мощность, температура и «Обучить ИИ» применяются при перезагрузке мозга.", "Power, temperature and training apply when the brain is reloaded."), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        col {
            Section(tr("3D-модель и оверлей", "3D model & overlay"))
            val ctx2 = LocalContext.current
            Text(if (s.glbName.isBlank()) tr("Встроенная модель: Plana", "Built-in model: Plana") else s.glbName, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickGlb) { Text(tr("Выбрать другую GLB/VRM", "Pick another GLB/VRM")) }
                OutlinedButton(onClick = {
                    val f = AvatarAssets.resetToBuiltIn(ctx2)
                    if (AvatarEngine.loadGlb(f)) s.glbName = ""
                }) { Text(tr("Plana", "Plana")) }
            }
            SliderRow(tr("Размер персонажа поверх экрана: ${s.overlayWidthDp} dp", "Overlay character size: ${s.overlayWidthDp} dp"), s.overlayWidthDp.toFloat(), 120f..520f) { s.overlayWidthDp = it.toInt(); MitaService.inst?.resizeOverlay(it.toInt()) }
            SwitchRow(tr("Гулять и телепортироваться сама", "Walk and teleport on her own"), s.autoWalk, { s.autoWalk = it })
            OutlinedButton(onClick = onOpenOverlayPerm) { Text(tr("Разрешение «Поверх других приложений»", "“Display over other apps” permission")) }
            Text(tr("Оверлей: тащи пальцем, щипок — размер, тап — реакция, двойной тап — микрофон, долгое нажатие — открыть приложение.", "Overlay: drag to move, pinch to resize, tap to poke, double-tap for mic, long-press to open the app."), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        col {
            Section(tr("Голос", "Voice"))
            SwitchRow(tr("Озвучка ответов", "Speak replies"), s.ttsEnabled, { s.ttsEnabled = it })
            SliderRow(tr("Высота русского голоса: %+.1f полутона (милее ↑)", "Russian voice pitch: %+.1f semitones (cuter ↑)").format(s.voicePitchRu), s.voicePitchRu, -2f..7f) { s.voicePitchRu = (it * 2).toInt() / 2f }
            SliderRow(tr("Высота английского голоса: %+.1f полутона", "English voice pitch: %+.1f semitones").format(s.voicePitchEn), s.voicePitchEn, -2f..7f) { s.voicePitchEn = (it * 2).toInt() / 2f }
            SliderRow(tr("Скорость: %.2f×", "Speed: %.2f×").format(s.voiceSpeed), s.voiceSpeed, 0.8f..1.5f) { s.voiceSpeed = (it * 20).toInt() / 20f }
            SliderRow(tr("Английский голос (Kokoro): ${kokoroNames.getOrElse(s.enSpeaker) { "#" + s.enSpeaker }}", "English voice (Kokoro): ${kokoroNames.getOrElse(s.enSpeaker) { "#" + s.enSpeaker }}"), s.enSpeaker.toFloat(), 0f..10f, 9) { s.enSpeaker = it.toInt() }
            SliderRow(tr("Сила липсинка: %.1f", "Lip-sync strength: %.1f").format(s.lipsync), s.lipsync, 0.3f..2f) { s.lipsync = (it * 10).toInt() / 10f }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.brain.testVoice(true) }) { Text(tr("Проверить RU", "Test RU")) }
                OutlinedButton(onClick = { app.brain.testVoice(false) }) { Text(tr("Проверить EN", "Test EN")) }
            }
            Text(tr("Распознавание речи", "Speech recognition"), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("auto" to "Auto", "ru" to "RU", "en" to "EN").forEach { (k, l) -> FilterChip(s.sttLang == k, { s.sttLang = k }, { Text(l) }) }
            }
            SwitchRow(tr("Отзываться только на имя «Мита»", "Respond only when called “Mita”"), s.wakeWord, { s.wakeWord = it }, tr("После обращения слушает ещё 45 секунд без имени", "After a call she keeps listening for 45 s without the name"))
        }

        col {
            Section(tr("Телефон", "Phone"))
            SwitchRow(tr("Видеть экран (контекст)", "See the screen (context)"), s.screenContext, { s.screenContext = it }, tr("Текст с экрана добавляется к твоим сообщениям. Нужна служба доступности.", "On-screen text is added to your messages. Needs the accessibility service."))
            SwitchRow(tr("Управление телефоном", "Phone control"), s.phoneControl, { s.phoneControl = it }, tr("Мита сможет сама жать кнопки, открывать приложения, листать. Включай осознанно: текст с экрана тоже попадает к модели.", "Mita can tap, open apps and scroll. Enable knowingly: on-screen text also reaches the model."))
            OutlinedButton(onClick = onOpenAccessibility) { Text(if (a11y) tr("Служба доступности: включена ✓", "Accessibility service: on ✓") else tr("Включить службу доступности", "Enable accessibility service")) }
        }

        col {
            Section(tr("Расширенные", "Advanced"))
            SwitchRow(tr("Показать расширенные настройки", "Show advanced settings"), s.advanced, { s.advanced = it })
            if (s.advanced) {
                SliderRow(tr("Контекст: ${if (s.ctxOverride == 0) "авто" else s.ctxOverride}", "Context: ${if (s.ctxOverride == 0) "auto" else s.ctxOverride}"), s.ctxOverride.toFloat(), 0f..16384f, 16) { s.ctxOverride = if (it < 512) 0 else (it / 1024).toInt() * 1024 }
                SliderRow(tr("Потоки CPU: ${if (s.threadsOverride == 0) "авто" else s.threadsOverride}", "CPU threads: ${if (s.threadsOverride == 0) "auto" else s.threadsOverride}"), s.threadsOverride.toFloat(), 0f..8f, 7) { s.threadsOverride = it.toInt() }
                Text(tr("Отчёт о модели (кости и морфы)", "Model report (bones & morphs)"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) { Text(report.ifBlank { "—" }, Modifier.padding(10.dp), fontSize = 10.sp, lineHeight = 13.sp) }
                Text(tr("Текущий системный промпт", "Current system prompt"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) { Text(Prompts.build(s, app.memory, false).take(2500), Modifier.padding(10.dp), fontSize = 10.sp, lineHeight = 13.sp) }
                OutlinedButton(onClick = { confirmReset = true }) { Text(tr("Стереть память Миты", "Erase Mita's memory")) }
            }
            Spacer(Modifier.height(90.dp))
        }
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text(tr("Стереть память?", "Erase memory?")) },
        confirmButton = { TextButton(onClick = { app.memory.clearAll(); confirmReset = false }) { Text(tr("Стереть", "Erase")) } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr("Отмена", "Cancel")) } }
    )
}
