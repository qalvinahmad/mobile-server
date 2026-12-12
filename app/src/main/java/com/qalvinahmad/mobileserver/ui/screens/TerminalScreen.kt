package com.qalvinahmad.mobileserver.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.Rootfs
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.ui.AppFilledIconButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.KeyCap
import com.qalvinahmad.mobileserver.ui.TerminalText
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Brand
import com.qalvinahmad.mobileserver.ui.theme.BrandInk
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.GeistMono
import com.qalvinahmad.mobileserver.ui.theme.Ink
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.Success
import com.qalvinahmad.mobileserver.ui.theme.TerminalBackground
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import kotlinx.coroutines.launch

@Composable
fun TerminalScreen(controller: ServerController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val lines by controller.terminal.lines.collectAsStateWithLifecycle()
    val running by controller.terminal.running.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val bringIntoView = remember { BringIntoViewRequester() }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.phase is Rootfs.Phase.Ready) {
        if (state.phase is Rootfs.Phase.Ready) controller.terminal.ensureStarted()
    }
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }

    fun send() {
        controller.terminal.sendLine(input)
        input = ""
        focusRequester.requestFocus()
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Terminal", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Text(
                    if (running) "Debian · bash" else "Shell is not running",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (running) Success else TextSecondary,
                )
            }
            IconButton(onClick = { controller.terminal.restart() }) {
                Icon(Lucide.RotateCw, contentDescription = "Restart shell", tint = TextSecondary)
            }
        }

        BlurLazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(ControlShape)
                .background(TerminalBackground),
            contentPadding = PaddingValues(12.dp),
            background = TerminalBackground,
        ) {
            itemsIndexed(lines) { _, line ->
                TerminalText(line)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyCap("Ctrl C") { controller.terminal.sendRaw("\u0003") }
            KeyCap("Tab") { controller.terminal.sendRaw("\t") }
            KeyCap("Esc") { controller.terminal.sendRaw("\u001b") }
            KeyCap("↑") { controller.terminal.sendRaw("\u001b[A") }
            KeyCap("↓") { controller.terminal.sendRaw("\u001b[B") }
            KeyCap("←") { controller.terminal.sendRaw("\u001b[D") }
            KeyCap("→") { controller.terminal.sendRaw("\u001b[C") }
            KeyCap("Clear") { controller.terminal.clear() }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .bringIntoViewRequester(bringIntoView)
                    .onFocusChanged {
                        if (it.isFocused) {
                            scope.launch { bringIntoView.bringIntoView() }
                        }
                    },
                placeholder = { Text("Type a command", color = TextSecondary) },
                singleLine = true,
                shape = ControlShape,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = GeistMono,
                    color = TextPrimary,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = Line,
                    focusedContainerColor = Ink,
                    unfocusedContainerColor = Ink,
                    cursorColor = Accent,
                ),
            )
            Spacer(Modifier.width(8.dp))
            AppFilledIconButton(onClick = { send() }, containerColor = Brand, contentColor = BrandInk) {
                Icon(Lucide.Send, contentDescription = "Send", modifier = Modifier.size(20.dp))
            }
        }
    }
}
