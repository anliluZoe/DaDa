package com.guanguanhua.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.guanguanhua.app.ui.HeadacheMonthsScreen
import com.guanguanhua.app.ui.HealthScreen
import com.guanguanhua.app.ui.LoadingScrim
import com.guanguanhua.app.ui.ProfileEditScreen
import com.guanguanhua.app.ui.ProfileScreen
import com.guanguanhua.app.ui.WidgetScreen
import com.guanguanhua.app.ui.theme.QTheme
import com.guanguanhua.app.ui.theme.GuanGuanHuaTheme
import com.guanguanhua.app.update.AppUpdates
import com.guanguanhua.app.update.UpdateCheckResult
import com.guanguanhua.app.widget.WidgetRefreshWorker
import kotlinx.coroutines.delay

private const val FOREGROUND_POLL_MS = 30_000L
private const val KEY_HEALTH_JUMP = "healthJump"

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab("health", "健康", Icons.Outlined.Favorite),
    Tab("trips", "足迹", Icons.Outlined.Map),
    Tab("profile", "我们", Icons.Outlined.People),
)

class MainActivity : ComponentActivity() {

    /** 从桌面组件点进来，打开「我们 → 桌面组件」。 */
    private val openWidget = mutableStateOf(false)

    /** 从经期提醒点进来，打开「健康」页。 */
    private val openCycle = mutableStateOf(false)

    private val openRecordStop = mutableStateOf(false)
    private val confirmEndTrip = mutableStateOf(false)
    private val keepTripGoing = mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openWidget.value = wantsWidget(intent)
        openCycle.value = wantsCycle(intent)
        openRecordStop.value = intent.getBooleanExtra(EXTRA_OPEN_RECORD_STOP, false)
        confirmEndTrip.value = intent.getBooleanExtra(EXTRA_CONFIRM_END_TRIP, false)
        keepTripGoing.value = intent.getBooleanExtra(EXTRA_TRIP_KEEP_GOING, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        openWidget.value = wantsWidget(intent)
        openCycle.value = wantsCycle(intent)
        openRecordStop.value = intent.getBooleanExtra(EXTRA_OPEN_RECORD_STOP, false)
        confirmEndTrip.value = intent.getBooleanExtra(EXTRA_CONFIRM_END_TRIP, false)
        keepTripGoing.value = intent.getBooleanExtra(EXTRA_TRIP_KEEP_GOING, false)
        setContent {
            val viewModel: AppViewModel = viewModel()
            val appearance by viewModel.appearance.collectAsStateWithLifecycle()
            GuanGuanHuaTheme(
                darkTheme = appearance.isDark(isSystemInDarkTheme()),
                theater = appearance == com.guanguanhua.app.ui.theme.Appearance.Theater,
            ) {
                val navController = rememberNavController()
                val session by viewModel.session.collectAsStateWithLifecycle()
                val trips by viewModel.trips.collectAsStateWithLifecycle()
                val status by viewModel.statusMessage.collectAsStateWithLifecycle()
                val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route
                val showBottomBar = session.joined && TABS.any { it.route == currentRoute }
                val startDestination = remember { if (session.joined) "health" else "profile" }
                val snackbar = remember { SnackbarHostState() }
                var askEndOnList by remember { mutableStateOf(false) }

                BackHandler(enabled = isBusy) { }

                Box(modifier = Modifier.fillMaxSize()) {
                    val lifecycleOwner = LocalLifecycleOwner.current
                    LaunchedEffect(lifecycleOwner, session.joined) {
                        if (!session.joined) return@LaunchedEffect
                        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            while (true) {
                                delay(FOREGROUND_POLL_MS)
                                viewModel.refresh(quiet = true)
                            }
                        }
                    }

                    LaunchedEffect(status) {
                        if (!status.isNullOrBlank()) {
                            snackbar.showSnackbar(status!!)
                            viewModel.consumeStatus()
                        }
                    }

                    LaunchedEffect(Unit) {
                        val result = AppUpdates.maybeCheckDaily(this@MainActivity)
                        if (result is UpdateCheckResult.Available) {
                            snackbar.showSnackbar(
                                message = "发现新版本 ${result.update.versionName}，去「我们」页更新",
                                duration = SnackbarDuration.Long,
                            )
                        }
                    }

                    val pendingWidget = openWidget.value
                    LaunchedEffect(pendingWidget, session.joined) {
                        if (!pendingWidget) return@LaunchedEffect
                        navController.navigate("profile") {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                        if (session.joined) {
                            navController.navigate("profile/widget") { launchSingleTop = true }
                        }
                        openWidget.value = false
                    }

                    LaunchedEffect(session.joined) {
                        if (session.joined) return@LaunchedEffect
                        navController.navigate("profile") {
                            popUpTo(navController.graph.findStartDestination().id) {
                                inclusive = false
                            }
                            launchSingleTop = true
                        }
                    }

                    val pendingCycle = openCycle.value
                    LaunchedEffect(pendingCycle, session.joined) {
                        if (!pendingCycle || !session.joined) return@LaunchedEffect
                        navController.navigate("health") {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                        openCycle.value = false
                    }

                    val pendingRecord = openRecordStop.value
                    LaunchedEffect(pendingRecord, session.joined) {
                        if (!pendingRecord || !session.joined) return@LaunchedEffect
                        navController.navigate("trips/record") { launchSingleTop = true }
                        openRecordStop.value = false
                    }
                    val pendingEnd = confirmEndTrip.value
                    LaunchedEffect(pendingEnd, session.joined) {
                        if (!pendingEnd || !session.joined) return@LaunchedEffect
                        askEndOnList = true
                        navController.navigate("trips") { launchSingleTop = true }
                        confirmEndTrip.value = false
                    }
                    LaunchedEffect(keepTripGoing.value) {
                        if (!keepTripGoing.value) return@LaunchedEffect
                        com.guanguanhua.app.notify.TripOngoing.cancelRemind(this@MainActivity)
                        keepTripGoing.value = false
                    }

                    Scaffold(
                        containerColor = QTheme.colors.canvas,
                        snackbarHost = { SnackbarHost(snackbar) },
                        bottomBar = {
                            if (showBottomBar) {
                                val q = QTheme.colors
                                Row(
                                    modifier = Modifier
                                        .windowInsetsPadding(WindowInsets.navigationBars)
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .clip(RoundedCornerShape(28.dp))
                                        .background(q.paper)
                                        .border(1.dp, q.lineStrong, RoundedCornerShape(28.dp))
                                        .padding(horizontal = 6.dp, vertical = 6.dp)
                                        .fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    TABS.forEach { tab ->
                                        val selected = currentRoute == tab.route
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(22.dp))
                                                .background(if (selected) q.skySoft else Color.Transparent)
                                                .clickable {
                                                    navController.navigate(tab.route) {
                                                        popUpTo(navController.graph.findStartDestination().id) {
                                                            saveState = true
                                                        }
                                                        launchSingleTop = true
                                                        restoreState = true
                                                    }
                                                }
                                                .padding(horizontal = 2.dp, vertical = 6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Icon(
                                                tab.icon,
                                                contentDescription = tab.label,
                                                tint = if (selected) q.sky else q.muted,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Text(
                                                tab.label,
                                                color = if (selected) q.sky else q.muted,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    ) { padding ->
                        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                            val activeTrip = trips.active
                            if (session.joined && activeTrip != null && currentRoute?.startsWith("trips") != true) {
                                com.guanguanhua.app.ui.TripBanner(
                                    name = activeTrip.name,
                                    onRecord = { navController.navigate("trips/record") { launchSingleTop = true } },
                                    onOpen = { navController.navigate("trips") { launchSingleTop = true } },
                                )
                            }
                        NavHost(
                            navController = navController,
                            startDestination = startDestination,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            composable("health") { entry ->
                                val jump by entry.savedStateHandle
                                    .getStateFlow<String?>(KEY_HEALTH_JUMP, null)
                                    .collectAsStateWithLifecycle()
                                HealthScreen(
                                    viewModel = viewModel,
                                    jump = jump,
                                    onJumpConsumed = { entry.savedStateHandle[KEY_HEALTH_JUMP] = null },
                                    onOpenMonths = { memberId ->
                                        navController.navigate("health/months/$memberId")
                                    },
                                )
                            }
                            composable(
                                route = "health/months/{memberId}",
                                arguments = listOf(navArgument("memberId") { type = NavType.LongType }),
                            ) { entry ->
                                val memberId = entry.arguments?.getLong("memberId")
                                    ?: viewModel.session.value.memberId
                                HeadacheMonthsScreen(
                                    viewModel = viewModel,
                                    memberId = memberId,
                                    onBack = { navController.popBackStack() },
                                    onPickMonth = { month ->
                                        navController.previousBackStackEntry?.savedStateHandle
                                            ?.set(KEY_HEALTH_JUMP, "$memberId|$month")
                                        navController.popBackStack()
                                    },
                                )
                            }
                            composable("profile") {
                                ProfileScreen(
                                    viewModel = viewModel,
                                    onOpenWidget = { navController.navigate("profile/widget") },
                                    onOpenEdit = { navController.navigate("profile/edit") },
                                )
                            }
                            composable("trips") {
                                com.guanguanhua.app.ui.TripListScreen(
                                    viewModel = viewModel,
                                    onStart = { navController.navigate("trips/start") },
                                    onRecord = { navController.navigate("trips/record") },
                                    onOpenRoute = { id -> navController.navigate("trips/$id") },
                                    askEnd = askEndOnList,
                                    onAskEndConsumed = { askEndOnList = false },
                                )
                            }
                            composable("trips/start") {
                                com.guanguanhua.app.ui.StartTripScreen(
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() },
                                )
                            }
                            composable("trips/record") {
                                com.guanguanhua.app.ui.RecordStopScreen(
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() },
                                    onOpenRoute = { id -> navController.navigate("trips/$id") },
                                )
                            }
                            composable(
                                route = "trips/{id}",
                                arguments = listOf(navArgument("id") { type = NavType.LongType }),
                            ) { entry ->
                                com.guanguanhua.app.ui.TripRouteScreen(
                                    viewModel = viewModel,
                                    tripId = entry.arguments?.getLong("id") ?: 0L,
                                    onBack = { navController.popBackStack() },
                                )
                            }
                            composable("profile/edit") {
                                ProfileEditScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                            }
                            composable("profile/widget") {
                                WidgetScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
                            }
                        }
                        }
                    }
                    LoadingScrim(visible = isBusy)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            WidgetRefreshWorker.enqueueSoon(this, delay = 20)
        }
    }

    companion object {
        const val EXTRA_OPEN_WIDGET = "openWidget"
        const val EXTRA_OPEN_CYCLE = "openCycle"
        const val EXTRA_OPEN_RECORD_STOP = "openRecordStop"
        const val EXTRA_CONFIRM_END_TRIP = "confirmEndTrip"
        const val EXTRA_TRIP_KEEP_GOING = "tripKeepGoing"
        const val ACTION_OPEN_WIDGET = "com.guanguanhua.app.OPEN_WIDGET"

        fun wantsWidget(intent: Intent?): Boolean =
            intent?.getBooleanExtra(EXTRA_OPEN_WIDGET, false) == true || intent?.action == ACTION_OPEN_WIDGET

        fun wantsCycle(intent: Intent?): Boolean = intent?.getBooleanExtra(EXTRA_OPEN_CYCLE, false) == true
    }
}
