@file:OptIn(ExperimentalMaterial3Api::class)

package com.aisuit.os

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.List as ListIcon
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

// ------------------------------------------------------------------------------------------
// Root + navigation
// ------------------------------------------------------------------------------------------

@Composable
fun AppRoot(c: AppController) {
    BackHandler(enabled = c.screen != Screen.Chat) { c.screen = Screen.Chat }
    Scaffold(
        containerColor = Palette.bg,
        bottomBar = { BottomBar(c) }
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            when (c.screen) {
                Screen.Chat -> ChatScreen(c)
                Screen.Studio -> StudioScreen(c)
                Screen.Files -> FilesScreen(c)
                Screen.Terminal -> TerminalScreen(c)
                Screen.Settings -> SettingsScreen(c)
            }
        }
    }
}

fun iconFor(s: Screen): ImageVector = when (s) {
    Screen.Chat -> Icons.Filled.Home
    Screen.Studio -> Icons.Filled.PlayArrow
    Screen.Files -> Icons.AutoMirrored.Filled.ListIcon
    Screen.Terminal -> Icons.Filled.Build
    Screen.Settings -> Icons.Filled.Settings
}

@Composable
fun BottomBar(c: AppController) {
    NavigationBar(
        containerColor = Palette.card,
        contentColor = Palette.text,
        tonalElevation = 0.dp
    ) {
        Screen.entries.forEach { s ->
            NavigationBarItem(
                selected = c.screen == s,
                onClick = { c.screen = s },
                icon = { Icon(iconFor(s), contentDescription = s.label) },
                label = { Text(s.label, fontSize = 11.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Palette.bg,
                    selectedTextColor = Palette.accent,
                    indicatorColor = Palette.accent,
                    unselectedIconColor = Palette.muted,
                    unselectedTextColor = Palette.muted
                )
            )
        }
    }
}

// ------------------------------------------------------------------------------------------
// Shared bits
// ------------------------------------------------------------------------------------------

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Palette.text,
    unfocusedTextColor = Palette.text,
    focusedBorderColor = Palette.accent,
    unfocusedBorderColor = Palette.border,
    cursorColor = Palette.accent,
    focusedLabelColor = Palette.accent,
    unfocusedLabelColor = Palette.muted,
    focusedContainerColor = Palette.card,
    unfocusedContainerColor = Palette.card
)

@Composable
fun ScreenHeader(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            color = Palette.text,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f)
        )
        trailing()
    }
}

// ------------------------------------------------------------------------------------------
// Chat
// ------------------------------------------------------------------------------------------

@Composable
fun ChatScreen(c: AppController) {
    val listState = rememberLazyListState()
    val count = c.messages.size + (if (c.busy) 1 else 0)
    LaunchedEffect(count) {
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) c.importUris(uris, true)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
    ) {
        ScreenHeader("✦  AI Suit OS") {
            IconButton(onClick = { c.newChat() }) {
                Icon(Icons.Filled.Refresh, contentDescription = "New chat", tint = Palette.muted)
            }
        }
        HorizontalDivider(color = Palette.border)
        Box(Modifier.weight(1f)) {
            if (c.messages.isEmpty() && !c.busy) {
                EmptyState(c)
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    items(c.messages, key = { it.id }) { m -> MessageItem(c, m) }
                    if (c.busy) {
                        item { StatusRow(c.status) }
                    }
                }
            }
        }
        InputBar(c, onAttach = { picker.launch(arrayOf("*/*")) })
    }
}

@Composable
fun EmptyState(c: AppController) {
    val suggestions = listOf(
        "3D aylanuvchi kub yasab ber (Three.js)",
        "Python bilan 1 dan 20 gacha Fibonacci chiqar",
        "SQL bilan o'quvchilar jadvali va o'rtacha ball"
    )
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("✦", color = Palette.accent, fontSize = 40.sp)
        Spacer(Modifier.height(8.dp))
        Text("AI Suit OS", color = Palette.text, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "Suhbatlash yoki topshiriq bering - men yozaman, ishga tushiraman, tekshiraman va tuzataman.",
            color = Palette.muted,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(20.dp))
        if (c.settings.apiKey.isBlank()) {
            Button(
                onClick = { c.screen = Screen.Settings },
                colors = ButtonDefaults.buttonColors(containerColor = Palette.accent, contentColor = Palette.bg)
            ) { Text("API kalitni kiritish") }
            Spacer(Modifier.height(16.dp))
        }
        suggestions.forEach { s ->
            Box(
                Modifier
                    .padding(vertical = 4.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.card)
                    .border(1.dp, Palette.border, RoundedCornerShape(14.dp))
                    .clickable { c.send(s) }
                    .padding(14.dp)
            ) {
                Text(s, color = Palette.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun StatusRow(status: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = Palette.accent
        )
        Spacer(Modifier.width(10.dp))
        Text(
            status.ifBlank { "..." },
            color = Palette.muted,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
fun AttachChip(name: String, onRemove: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.card)
            .border(1.dp, Palette.border, RoundedCornerShape(10.dp))
            .padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            color = Palette.text,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp)
        )
        IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Remove", tint = Palette.muted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
fun InputBar(c: AppController, onAttach: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Palette.bg)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        if (c.pending.isNotEmpty()) {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                c.pending.toList().forEach { f ->
                    AttachChip(f.name) { c.pending.remove(f) }
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            IconButton(onClick = onAttach) {
                Icon(Icons.Filled.Add, contentDescription = "Attach", tint = Palette.muted)
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Xabar yozing...", color = Palette.muted) },
                maxLines = 5,
                shape = RoundedCornerShape(20.dp),
                colors = fieldColors()
            )
            Spacer(Modifier.width(8.dp))
            if (c.busy) {
                FilledIconButton(
                    onClick = { c.stop() },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Palette.border,
                        contentColor = Palette.text
                    )
                ) { Icon(Icons.Filled.Close, contentDescription = "Stop") }
            } else {
                FilledIconButton(
                    onClick = {
                        val t = text
                        text = ""
                        c.send(t)
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Palette.accent,
                        contentColor = Palette.bg
                    )
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
            }
        }
    }
}

@Composable
fun MessageItem(c: AppController, m: ChatMessage) {
    if (m.role == "user") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Box(
                Modifier
                    .widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                    .background(Palette.border)
                    .padding(12.dp)
            ) {
                SelectionContainer {
                    Text(m.text, color = Palette.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (m.attachments.isNotEmpty()) {
                Text(
                    "📎 " + m.attachments.joinToString(", "),
                    color = Palette.muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    } else {
        Row(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Palette.accent),
                contentAlignment = Alignment.Center
            ) { Text("✦", color = Palette.bg, fontSize = 14.sp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (m.thinking.isNotBlank()) ThinkingCard(m.thinking)
                if (m.actions.isNotEmpty()) ActionList(m.actions)
                if (m.text.isNotBlank()) RichText(m.text)
                if (m.actions.any { it.kind == "run" }) {
                    TextButton(onClick = { c.screen = Screen.Studio }) {
                        Text("▶  Studio'da ochish", color = Palette.accent)
                    }
                }
            }
        }
    }
}

@Composable
fun ThinkingCard(text: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.card)
            .border(1.dp, Palette.border, RoundedCornerShape(12.dp))
            .animateContentSize()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Thinking & Strategy",
                color = Palette.muted,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f)
            )
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = Palette.muted
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            SelectionContainer {
                Text(
                    text,
                    color = Palette.muted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                )
            }
        }
    }
}

@Composable
fun ActionList(actions: List<ActionLog>) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.card)
            .border(1.dp, Palette.border, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        actions.forEach { a ->
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    if (a.ok) Icons.Filled.Check else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (a.ok) Palette.sage else Palette.danger,
                    modifier = Modifier
                        .size(16.dp)
                        .padding(top = 2.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(a.title, color = Palette.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (a.detail.isNotBlank()) {
                        Text(
                            a.detail.take(160),
                            color = Palette.muted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RichText(text: String) {
    val parts = text.split("```")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEachIndexed { i, p ->
            if (i % 2 == 1) {
                val body = p.substringAfter('\n', p).trimEnd()
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.card)
                        .border(1.dp, Palette.border, RoundedCornerShape(10.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    SelectionContainer {
                        Text(body, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Palette.text)
                    }
                }
            } else if (p.isNotBlank()) {
                SelectionContainer {
                    Text(p.trim(), color = Palette.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------
// Studio
// ------------------------------------------------------------------------------------------

@Composable
fun StudioScreen(c: AppController) {
    val s = c.studio
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
    ) {
        ScreenHeader("Studio") {
            Text(
                s.status,
                color = Palette.muted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 130.dp)
            )
            IconButton(onClick = { c.rerunStudio() }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Re-run", tint = Palette.text)
            }
            IconButton(onClick = { s.clear() }) {
                Icon(Icons.Filled.Delete, contentDescription = "Clear", tint = Palette.muted)
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, Palette.border, RoundedCornerShape(14.dp))
        ) {
            AndroidView(
                factory = { _ ->
                    val parent = s.webView.parent as? ViewGroup
                    parent?.removeView(s.webView)
                    s.webView
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { if (s.recording) s.stopRecording() else s.startRecording() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (s.recording) Palette.danger else Palette.card,
                    contentColor = Palette.text
                )
            ) { Text(if (s.recording) "■  Stop & saqlash" else "●  Video yozish") }
            Spacer(Modifier.width(10.dp))
            Text(
                "Downloads papkasiga .mp4/.webm",
                color = Palette.muted,
                fontSize = 11.sp
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .background(Palette.card)
                .verticalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            if (s.lastErrors.isNotBlank()) {
                Text(s.lastErrors, color = Palette.danger, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (s.lastLogs.isNotBlank()) {
                Text(s.lastLogs, color = Palette.text, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (s.lastErrors.isBlank() && s.lastLogs.isBlank()) {
                Text("Console bo'sh", color = Palette.muted, fontSize = 11.sp)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------
// Files
// ------------------------------------------------------------------------------------------

@Composable
fun FilesScreen(c: AppController) {
    LaunchedEffect(Unit) { c.refreshFiles() }
    var selected by remember { mutableStateOf<File?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) c.importUris(uris, false)
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
    ) {
        ScreenHeader("Files") {
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                Text("+ Import", color = Palette.accent)
            }
        }
        HorizontalDivider(color = Palette.border)
        if (c.files.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Fayllar yo'q. Import qiling yoki AI fayl yaratsin.",
                    color = Palette.muted,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(c.files, key = { it.absolutePath }) { f ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.card)
                            .border(1.dp, Palette.border, RoundedCornerShape(12.dp))
                            .clickable { selected = f }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                c.sandbox.relPath(f),
                                color = Palette.text,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                (f.length() / 1024).toString() + " KB",
                                color = Palette.muted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }

    val f = selected
    if (f != null) {
        val preview = remember(f) { c.sandbox.previewOf(f) }
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = Palette.card,
            titleContentColor = Palette.text,
            textContentColor = Palette.muted,
            title = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(preview, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        c.sandbox.deleteFile(f)
                        c.refreshFiles()
                        selected = null
                    }) { Text("O'chirish", color = Palette.danger) }
                    if (langForExt(f.extension) != null) {
                        TextButton(onClick = {
                            c.openInStudio(f)
                            selected = null
                        }) { Text("Ishga tushirish", color = Palette.accent) }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) { Text("Yopish", color = Palette.text) }
            }
        )
    }
}

// ------------------------------------------------------------------------------------------
// Terminal
// ------------------------------------------------------------------------------------------

@Composable
fun TerminalScreen(c: AppController) {
    var input by rememberSaveable { mutableStateOf("") }
    val state = rememberLazyListState()
    LaunchedEffect(c.termLines.size) {
        if (c.termLines.isNotEmpty()) state.animateScrollToItem(c.termLines.size - 1)
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
    ) {
        ScreenHeader("Terminal") {
            TextButton(onClick = { c.runTerminal("help") }) { Text("help", color = Palette.accent) }
            TextButton(onClick = { c.runTerminal("ls") }) { Text("ls", color = Palette.accent) }
            TextButton(onClick = { c.runTerminal("clear") }) { Text("clear", color = Palette.muted) }
        }
        HorizontalDivider(color = Palette.border)
        LazyColumn(
            state = state,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(c.termLines) { l ->
                Text(
                    l.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = when (l.kind) {
                        0 -> Palette.accent
                        2 -> Palette.danger
                        else -> Palette.text
                    }
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .background(Palette.card)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("\$", color = Palette.accent, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("buyruq...", color = Palette.muted) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Send
                ),
                keyboardActions = KeyboardActions(onSend = {
                    val t = input
                    input = ""
                    c.runTerminal(t)
                }),
                colors = fieldColors()
            )
        }
    }
}

// ------------------------------------------------------------------------------------------
// Settings
// ------------------------------------------------------------------------------------------

@Composable
fun SettingsScreen(c: AppController) {
    val s = c.settings
    var provider by remember { mutableStateOf(s.provider) }
    var baseUrl by remember { mutableStateOf(s.baseUrl) }
    var apiKey by remember { mutableStateOf(s.apiKey) }
    var model by remember { mutableStateOf(s.model) }
    var maxTokens by remember { mutableStateOf(s.maxTokens.toString()) }
    var vision by remember { mutableStateOf(s.vision) }
    var saved by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", color = Palette.text, style = MaterialTheme.typography.titleLarge)
        Text("Provayder (OpenAI-compatible)", color = Palette.muted, style = MaterialTheme.typography.labelMedium)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val names = PROVIDERS.map { it.name } + "Custom"
            names.forEach { n ->
                FilterChip(
                    selected = provider == n,
                    onClick = {
                        provider = n
                        val p = PROVIDERS.firstOrNull { it.name == n }
                        if (p != null) {
                            baseUrl = p.baseUrl
                            model = p.defaultModel
                            vision = p.vision
                        }
                        saved = false
                    },
                    label = { Text(n) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = Palette.card,
                        labelColor = Palette.text,
                        selectedContainerColor = Palette.accent,
                        selectedLabelColor = Palette.bg
                    )
                )
            }
        }
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it; saved = false },
            label = { Text("Base URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors()
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it; saved = false },
            label = { Text("API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors()
        )
        OutlinedTextField(
            value = model,
            onValueChange = { model = it; saved = false },
            label = { Text("Model") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors()
        )
        OutlinedTextField(
            value = maxTokens,
            onValueChange = { v -> maxTokens = v.filter { ch -> ch.isDigit() }; saved = false },
            label = { Text("max_tokens") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Vision (Eyes)", color = Palette.text, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Skrinshotni (512px, JPEG 60%) vision modelga yuboradi",
                    color = Palette.muted,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = vision,
                onCheckedChange = { vision = it; saved = false },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Palette.bg,
                    checkedTrackColor = Palette.accent,
                    uncheckedThumbColor = Palette.muted,
                    uncheckedTrackColor = Palette.card,
                    uncheckedBorderColor = Palette.border
                )
            )
        }
        Button(
            onClick = {
                s.provider = provider
                s.baseUrl = baseUrl.trim()
                s.apiKey = apiKey.trim()
                s.model = model.trim()
                s.maxTokens = (maxTokens.toIntOrNull() ?: 4096).coerceIn(256, 16000)
                s.vision = vision
                s.save()
                saved = true
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Palette.accent, contentColor = Palette.bg)
        ) { Text(if (saved) "Saqlandi ✓" else "Saqlash") }
        Text(
            "Kalit qurilmada shifrlangan holda saqlanadi. Kontekst oxirgi 4 ta suhbat navbatigacha siqiladi.",
            color = Palette.muted,
            fontSize = 12.sp
        )
    }
}
