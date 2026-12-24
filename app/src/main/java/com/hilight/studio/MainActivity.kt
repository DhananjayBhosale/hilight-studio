package com.hilight.studio

import android.content.Intent
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    /** Counts the "open Setup" intents this instance received, so each one switches the tab. */
    private var setupRequests by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity still holds the intent it was started with, but the user may have left
        // Setup since; its saved tab wins.
        if (savedInstanceState == null) noteSetupRequest(intent)
        val store = Store.get(this)
        setContent {
            val dynamic by store.dynamicColor.collectAsStateWithLifecycle()
            HiLightTheme(dynamicColor = dynamic) {
                App(store, setupRequests)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        noteSetupRequest(intent)
    }

    private fun noteSetupRequest(intent: Intent?) {
        if (intent?.action == OPEN_SETUP_ACTION) setupRequests++
    }

    override fun onResume() {
        super.onResume()
        val store = Store.get(this)
        store.syncForegroundWatcher()
        // The renderer and status file are read on IO first, so resuming never waits on them on
        // the main thread (review 2 #9).
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { store.prefetchStatus() }
            store.refreshStatus()
        }
    }

    /** A test the user started by hand must not outlive the screen they started it from. */
    override fun onStop() {
        super.onStop()
        Store.get(this).stopPreview()
    }
}

private enum class Tab(@StringRes val labelRes: Int, val icon: ImageVector) {
    LIVE(R.string.tab_live, Icons.Rounded.Lightbulb),
    AMBIENT(R.string.tab_style, Icons.Rounded.Tune),
    APPS(R.string.tab_apps, Icons.Rounded.Apps),
    SETUP(R.string.tab_setup, Icons.Rounded.DisplaySettings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(store: Store, setupRequests: Int) {
    // saved, so a rotation or a recreated activity does not drop the user back on Live
    var tabIndex by rememberSaveable { mutableIntStateOf(if (setupRequests > 0) Tab.SETUP.ordinal else 0) }
    // An intent that reaches an existing or restored activity overrides the saved tab.
    LaunchedEffect(setupRequests) { if (setupRequests > 0) tabIndex = Tab.SETUP.ordinal }
    // The inspector's "Add app rule" names an app; the Apps tab opens its editor.
    val ruleRequest by store.ruleRequest.collectAsStateWithLifecycle()
    LaunchedEffect(ruleRequest) { if (ruleRequest != null) tabIndex = Tab.APPS.ordinal }
    val tab = Tab.entries[tabIndex.coerceIn(0, Tab.entries.lastIndex)]
    val status by store.status.collectAsStateWithLifecycle()
    val active by store.activeTransport.collectAsStateWithLifecycle()
    val previewRun by store.previewRun.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val snackbar = remember { SnackbarHostState() }
    AskWhenNotificationsAreNeeded(store)

    // Tied to the lifecycle, not just the composition: a plain LaunchedEffect keeps its coroutine
    // running once the activity stops, so this polled the helper over binder and file I/O every 1.5s
    // in the background, for a screen nobody was looking at.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // A slow Shizuku renderer is waited for here, not on the main thread.
                withContext(Dispatchers.IO) { store.prefetchStatus() }
                store.refreshStatus()
                delay(1500)
            }
        }
    }

    // Play builds offer the supporter choice once after an update; GitHub builds show nothing.
    SupportPromptOnUpdate()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SwipeableSnackbarHost(snackbar) },
        topBar = {
            // single-line bar: the hero already carries the visual weight
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.hilight_logo),
                            contentDescription = stringResource(R.string.app_logo_description),
                            modifier = Modifier.size(32.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.app_brand_short),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                },
                actions = {
                    val rendererConnected = store.isRendererConnectedForUi(status)
                    LivePill(
                        text = if (rendererConnected) {
                            stringResource(
                                R.string.main_connected_pill,
                                status.ledCount,
                                stringResource(active.labelRes),
                            )
                        } else {
                            stringResource(R.string.main_not_connected)
                        },
                        ok = rendererConnected,
                        modifier = Modifier.padding(end = 16.dp),
                        onClick = if (rendererConnected) null else {
                            { tabIndex = Tab.SETUP.ordinal }
                        },
                        onClickLabel = stringResource(R.string.live_status_open_setup),
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = {
                            if (tab != t) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            tabIndex = t.ordinal
                        },
                        icon = { Icon(t.icon, contentDescription = stringResource(t.labelRes)) },
                        label = { Text(stringResource(t.labelRes)) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { pad ->
        CompositionLocalProvider(LocalSnackbar provides snackbar, LocalPreviewRun provides previewRun) {
            // AnimatedContent disposes the tab it leaves. Keep each tab's saved UI state (Setup's
            // open sections, scroll position) so coming back finds it as it was (#73).
            val tabStates = rememberSaveableStateHolder()
            // tabs slide in the direction of travel, like the system's pagers
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val dir = if (forward) 1 else -1
                    (slideInHorizontally(tween(320)) { w -> dir * w / 8 } + fadeIn(tween(220)))
                        .togetherWith(
                            slideOutHorizontally(tween(320)) { w -> -dir * w / 8 } + fadeOut(tween(160))
                        )
                },
                label = "tab",
                modifier = Modifier.padding(pad),
            ) { current ->
                tabStates.SaveableStateProvider(current.name) {
                    if (current == Tab.APPS) {
                        // Apps scrolls its own keyed lazy list, so long rule sets compose only
                        // what is on screen (finding 10).
                        AppRulesScreen(store)
                    } else Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        when (current) {
                            Tab.LIVE -> LiveScreen(
                                store,
                                onOpenSetup = { tabIndex = Tab.SETUP.ordinal },
                                onOpenStyle = { tabIndex = Tab.AMBIENT.ordinal },
                                onOpenApps = { tabIndex = Tab.APPS.ordinal },
                            )
                            Tab.AMBIENT -> AmbientScreen(store)
                            Tab.APPS -> Unit
                            Tab.SETUP -> SetupScreen(store)
                        }
                        Spacer(Modifier.height(28.dp))
                    }
                }
            }
        }
    }
}
