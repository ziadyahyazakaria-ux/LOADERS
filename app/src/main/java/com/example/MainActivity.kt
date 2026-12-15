package com.example

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.LocalizedAppWrapper
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadStatus
import com.example.domain.model.ThemeMode
import com.example.download.DownloadForegroundService
import com.example.ui.components.LoadersMotionSpecs
import com.example.ui.components.rememberReduceMotion
import com.example.ui.navigation.LoadersRoute
import com.example.ui.screens.downloads.DownloadsScreen
import com.example.ui.screens.downloads.DownloadsViewModel
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.library.LibraryScreen
import com.example.ui.screens.library.LibraryViewModel
import com.example.ui.screens.licenses.LicensesScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.SettingsViewModel
import com.example.ui.theme.LoadersTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private val pendingSharedText = MutableStateFlow<String?>(null)
  private val pendingOpenDownloads = MutableStateFlow(false)

  override fun onCreate(savedInstanceState: Bundle?) {
    installSplashScreen()
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    consumeIncomingIntent(intent)

    val app = application as LoadersApplication
    val container = app.container

    setContent {
      val settings by container.settingsDataStore.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppSettings())
      val tasks by container.downloadQueueManager.tasksFlow
        .collectAsStateWithLifecycle(initialValue = emptyList())
      val activeCount = tasks.count { it.status.isActiveWork || it.status == DownloadStatus.PAUSED }

      val sharedText by pendingSharedText.collectAsStateWithLifecycle()
      val openDownloads by pendingOpenDownloads.collectAsStateWithLifecycle()

      val useDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
      }

      SideEffect {
        val statusBar = if (useDark) {
          SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
          SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        val navBar = if (useDark) {
          SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
          SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = statusBar, navigationBarStyle = navBar)
      }

      val reduceMotion = rememberReduceMotion()

      LocalizedAppWrapper(language = settings.language) {
        LoadersTheme(
          themeMode = settings.themeMode,
          dynamicColor = false,
          animateThemeSwitch = !reduceMotion,
        ) {
          LoadersAppShell(
            container = container,
            activeDownloadCount = activeCount,
            sharedText = sharedText,
            onSharedTextConsumed = { pendingSharedText.value = null },
            openDownloadsRequested = openDownloads,
            onOpenDownloadsConsumed = { pendingOpenDownloads.value = false },
            reduceMotion = reduceMotion,
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    consumeIncomingIntent(intent)
  }

  private fun consumeIncomingIntent(intent: Intent?) {
    if (intent == null) return
    if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
      intent.getStringExtra(Intent.EXTRA_TEXT)?.let {
        pendingSharedText.value = it
      }
    }
    if (intent.getBooleanExtra(DownloadForegroundService.EXTRA_OPEN_DOWNLOADS, false)) {
      pendingOpenDownloads.value = true
    }
  }
}

private data class TopLevelTab(
  val route: LoadersRoute,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

@Composable
fun LoadersAppShell(
  container: AppContainer,
  activeDownloadCount: Int,
  sharedText: String?,
  onSharedTextConsumed: () -> Unit,
  openDownloadsRequested: Boolean,
  onOpenDownloadsConsumed: () -> Unit,
  reduceMotion: Boolean = rememberReduceMotion(),
) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDest = backStackEntry?.destination
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  val homeViewModel: HomeViewModel = viewModel(
    factory = HomeViewModel.Factory(
      appContext = navController.context.applicationContext,
      downloadEngine = container.downloadEngine,
      queueManager = container.downloadQueueManager,
      settingsDataStore = container.settingsDataStore,
      platformLogoRepository = container.platformLogoRepository,
      updateManager = container.componentUpdateManager,
      downloadRepository = container.downloadRepository,
    ),
  )

  LaunchedEffect(sharedText) {
    if (!sharedText.isNullOrBlank()) {
      navController.navigate(LoadersRoute.Home) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
      }
      homeViewModel.handleSharedText(sharedText)
      onSharedTextConsumed()
    }
  }

  LaunchedEffect(openDownloadsRequested) {
    if (openDownloadsRequested) {
      navController.navigate(LoadersRoute.Downloads) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
      }
      onOpenDownloadsConsumed()
    }
  }

  val topTabs = listOf(
    TopLevelTab(LoadersRoute.Home, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    TopLevelTab(LoadersRoute.Downloads, R.string.nav_downloads, Icons.Filled.Downloading, Icons.Outlined.Downloading, "nav_downloads"),
    TopLevelTab(LoadersRoute.Library, R.string.nav_library, Icons.Filled.FolderCopy, Icons.Outlined.FolderCopy, "nav_library"),
    TopLevelTab(LoadersRoute.Settings, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"),
  )

  val isTopLevel = currentDest == null || topTabs.any { tab ->
    currentDest.hasRoute(tab.route::class)
  }

  fun navigateTab(route: LoadersRoute) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  val navBarItemColors = NavigationBarItemDefaults.colors(
    selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
    selectedTextColor = MaterialTheme.colorScheme.onSurface,
    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
  )

  val navRailItemColors = NavigationRailItemDefaults.colors(
    selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
    selectedTextColor = MaterialTheme.colorScheme.onSurface,
    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
  )

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      snackbarHost = { SnackbarHost(snackbarHostState) },
      containerColor = MaterialTheme.colorScheme.background,
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      bottomBar = {
        if (!useRail && isTopLevel) {
          NavigationBar(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
          ) {
            topTabs.forEach { tab ->
              val selected = currentDest?.hasRoute(tab.route::class) == true
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTab(tab.route) },
                colors = navBarItemColors,
                icon = {
                  TabIcon(
                    tab = tab,
                    selected = selected,
                    badgeCount = if (tab.route == LoadersRoute.Downloads) activeDownloadCount else 0,
                  )
                },
                label = {
                  Text(
                    text = stringResource(tab.labelRes),
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  )
                },
                modifier = Modifier.testTag(tab.testTag),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        if (useRail && isTopLevel) {
          NavigationRail(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
          ) {
            topTabs.forEach { tab ->
              val selected = currentDest?.hasRoute(tab.route::class) == true
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTab(tab.route) },
                colors = navRailItemColors,
                icon = {
                  TabIcon(
                    tab = tab,
                    selected = selected,
                    badgeCount = if (tab.route == LoadersRoute.Downloads) activeDownloadCount else 0,
                  )
                },
                label = {
                  Text(
                    text = stringResource(tab.labelRes),
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  )
                },
                modifier = Modifier.testTag(tab.testTag),
              )
            }
          }
        }

        NavHost(
          navController = navController,
          startDestination = LoadersRoute.Home,
          enterTransition = {
            if (reduceMotion) {
              EnterTransition.None
            } else {
              fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) +
                slideInHorizontally(tween(LoadersMotionSpecs.DURATION_STANDARD)) { it / 18 }
            }
          },
          exitTransition = {
            if (reduceMotion) {
              ExitTransition.None
            } else {
              fadeOut(tween(LoadersMotionSpecs.DURATION_FAST))
            }
          },
          popEnterTransition = {
            if (reduceMotion) {
              EnterTransition.None
            } else {
              fadeIn(tween(LoadersMotionSpecs.DURATION_FAST))
            }
          },
          popExitTransition = {
            if (reduceMotion) {
              ExitTransition.None
            } else {
              fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) +
                slideOutHorizontally(tween(LoadersMotionSpecs.DURATION_STANDARD)) { it / 18 }
            }
          },
          modifier = Modifier.weight(1f),
        ) {
          composable<LoadersRoute.Home> {
            HomeScreen(
              viewModel = homeViewModel,
              onNavigateToDownloads = { navigateTab(LoadersRoute.Downloads) },
              onNavigateToLibrary = { navigateTab(LoadersRoute.Library) },
            )
          }

          composable<LoadersRoute.Downloads> {
            val vm: DownloadsViewModel = viewModel(
              factory = DownloadsViewModel.Factory(container.downloadQueueManager),
            )
            DownloadsScreen(
              viewModel = vm,
              mediaStoreSaver = container.mediaStoreSaver,
              onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
            )
          }

          composable<LoadersRoute.Library> {
            val vm: LibraryViewModel = viewModel(
              factory = LibraryViewModel.Factory(
                appContext = navController.context.applicationContext,
                downloadRepository = container.downloadRepository,
                queueManager = container.downloadQueueManager,
                mediaStoreSaver = container.mediaStoreSaver,
              ),
            )
            LibraryScreen(
              viewModel = vm,
              mediaStoreSaver = container.mediaStoreSaver,
              onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
            )
          }

          composable<LoadersRoute.Settings> {
            val vm: SettingsViewModel = viewModel(
              factory = SettingsViewModel.Factory(
                appContext = navController.context.applicationContext,
                settingsDataStore = container.settingsDataStore,
                updateManager = container.componentUpdateManager,
                downloadRepository = container.downloadRepository,
                downloadEngine = container.downloadEngine,
                diagnosticsLog = container.diagnosticsLog,
              ),
            )
            SettingsScreen(
              viewModel = vm,
              onNavigateToLicenses = { navController.navigate(LoadersRoute.Licenses) },
              onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
            )
          }

          composable<LoadersRoute.Licenses> {
            LicensesScreen(
              onNavigateBack = { navController.popBackStack() },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun TabIcon(
  tab: TopLevelTab,
  selected: Boolean,
  badgeCount: Int,
) {
  val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
  if (badgeCount > 0) {
    BadgedBox(
      badge = {
        Badge(
          containerColor = MaterialTheme.colorScheme.secondary,
          contentColor = MaterialTheme.colorScheme.onSecondary,
        ) {
          Text(badgeCount.toString())
        }
      },
    ) {
      Icon(icon, contentDescription = stringResource(tab.labelRes))
    }
  } else {
    Icon(icon, contentDescription = stringResource(tab.labelRes))
  }
}
