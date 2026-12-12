package com.qalvinahmad.mobileserver.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.screens.HomeScreen
import com.qalvinahmad.mobileserver.ui.screens.ProjectsScreen
import com.qalvinahmad.mobileserver.ui.screens.ServicesScreen
import com.qalvinahmad.mobileserver.ui.screens.SettingsScreen
import com.qalvinahmad.mobileserver.ui.screens.TerminalScreen
import com.qalvinahmad.mobileserver.ui.screens.TunnelScreen
import com.qalvinahmad.mobileserver.ui.theme.Brand
import com.qalvinahmad.mobileserver.ui.theme.BrandText
import com.qalvinahmad.mobileserver.ui.theme.Ink
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.Motion
import com.qalvinahmad.mobileserver.ui.theme.Surface
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("Home", Lucide.House),
    Tab("Services", Lucide.Server),
    Tab("Projects", Lucide.Folder),
    Tab("Terminal", Lucide.Terminal),
    Tab("Tunnel", Lucide.Cloud),
)

@Composable
fun AppRoot(controller: ServerController) {
    val state by controller.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Settings is a page pushed on top of Home, not a tab of its own.
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val screens = rememberSaveableStateHolder()
    val context = LocalContext.current
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    BackHandler(enabled = settingsOpen || tab != 0) {
        if (settingsOpen) settingsOpen = false else tab = 0
    }

    Scaffold(
        containerColor = Ink,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (!imeVisible) {
                BottomBar(selected = tab) { index ->
                    settingsOpen = false
                    tab = index
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).statusBarsPadding()) {
            if (tab == 0) {
                AnimatedContent(
                    targetState = settingsOpen,
                    transitionSpec = {
                        // Settings comes from the side its button is on, and goes back there faster.
                        val ms = if (targetState) Motion.PUSH else Motion.POP
                        val side = if (targetState) 1 else -1
                        (slideInHorizontally(tween(ms, easing = Motion.EaseOut)) { side * it / 8 } +
                            fadeIn(tween(ms, easing = Motion.EaseOut))) togetherWith
                            (slideOutHorizontally(tween(ms, easing = Motion.EaseOut)) { -side * it / 8 } +
                                fadeOut(tween(ms / 2, easing = Motion.EaseOut)))
                    },
                    label = "settings",
                ) { open ->
                    if (open) {
                        SettingsScreen(state, controller, onBack = { settingsOpen = false })
                    } else {
                        screens.SaveableStateProvider("home") {
                            HomeScreen(
                                state = state,
                                controller = controller,
                                onServices = { tab = 1 },
                                onTunnel = { tab = 4 },
                                onSettings = { settingsOpen = true },
                            )
                        }
                    }
                }
            } else {
                screens.SaveableStateProvider(tab) {
                    when (tab) {
                        1 -> ServicesScreen(state, controller)
                        2 -> ProjectsScreen(state, controller)
                        3 -> TerminalScreen(controller)
                        else -> TunnelScreen(state, controller)
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Surface)) {
        HorizontalDivider(color = Line)
        Row(Modifier.navigationBarsPadding().fillMaxWidth().selectableGroup()) {
            tabs.forEachIndexed { index, item ->
                BottomBarItem(
                    item = item,
                    selected = index == selected,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelect(index) },
                )
            }
        }
    }
}

@Composable
private fun BottomBarItem(item: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val color by animateColorAsState(
        if (selected) BrandText else TextSecondary,
        tween(Motion.COLOR),
        label = "tab",
    )
    Column(
        modifier = modifier
            .height(64.dp)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .width(32.dp)
                .height(3.dp)
                .background(
                    if (selected) Brand else Color.Transparent,
                    RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp),
                ),
        )
        Column(
            modifier = Modifier.weight(1f).pressScale(source),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(item.icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                item.label,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
