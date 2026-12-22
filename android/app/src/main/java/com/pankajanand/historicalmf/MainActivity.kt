package com.pankajanand.historicalmf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pankajanand.historicalmf.ui.screens.CalculatorsScreen
import com.pankajanand.historicalmf.ui.screens.CategoryRankingsScreen
import com.pankajanand.historicalmf.ui.screens.ExploreScreen
import com.pankajanand.historicalmf.ui.screens.HomeScreen
import com.pankajanand.historicalmf.ui.screens.PortfolioScreen
import com.pankajanand.historicalmf.ui.screens.SchemeDetailScreen
import com.pankajanand.historicalmf.ui.screens.SyncScreen
import com.pankajanand.historicalmf.ui.screens.WatchlistCompareScreen
import com.pankajanand.historicalmf.ui.theme.MfExplorerTheme
import kotlinx.coroutines.launch

private enum class BottomTab(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Home", Icons.Default.Home),
    Explore("explore", "Explore", Icons.Default.Search),
    Watchlist("watchlist", "Watchlist", Icons.Default.Bookmark),
    Tools("tools", "Tools", Icons.Default.Calculate),
    Portfolio("portfolio", "Portfolio", Icons.Default.AccountBalanceWallet)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as MfExplorerApp).repository

        setContent {
            val themeMode by repo.themeMode.collectAsState()
            MfExplorerTheme(themeMode = themeMode) {
                MfExplorerRoot(repo)
            }
        }
    }
}

@Composable
private fun MfExplorerRoot(repository: com.pankajanand.historicalmf.data.MfRepository) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var ready by remember { mutableStateOf(false) }
    var calcSchemeCode by remember { mutableStateOf<Int?>(null) }
    var calcIsSip by remember { mutableStateOf(true) }
    var portfolioSchemeCode by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) {
        repository.ensureSeedLoaded()
        ready = true
    }

    fun showMessage(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    if (!ready) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator()
                Text(
                    "Loading mutual fund catalog...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = BottomTab.entries.any { it.route == currentRoute }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                Column {
                    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        BottomTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = { navigateToTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = BottomTab.Home.route,
            modifier = Modifier.padding(padding)
        ) {
            composable(BottomTab.Home.route) {
                HomeScreen(
                    repository = repository,
                    onOpenScheme = { code -> navController.navigate("scheme/$code") },
                    onGoExplore = { navigateToTab(BottomTab.Explore.route) },
                    onGoWatchlist = { navigateToTab(BottomTab.Watchlist.route) },
                    onGoCalculators = { isSip ->
                        calcIsSip = isSip
                        navigateToTab(BottomTab.Tools.route)
                    },
                    onGoPortfolio = { navigateToTab(BottomTab.Portfolio.route) },
                    onGoRankings = { navController.navigate("rankings") },
                    onGoSync = { navController.navigate("sync") },
                    onShowMessage = ::showMessage
                )
            }
            composable(BottomTab.Explore.route) {
                ExploreScreen(
                    repository = repository,
                    onOpenScheme = { code -> navController.navigate("scheme/$code") },
                    onGoRankings = { navController.navigate("rankings") },
                    onGoToSync = { navController.navigate("sync") },
                    onShowMessage = ::showMessage
                )
            }
            composable(BottomTab.Watchlist.route) {
                WatchlistCompareScreen(
                    repository = repository,
                    onOpenScheme = { code -> navController.navigate("scheme/$code") },
                    onGoToSync = { navController.navigate("sync") },
                    onShowMessage = ::showMessage
                )
            }
            composable(BottomTab.Tools.route) {
                CalculatorsScreen(
                    repository = repository,
                    preselectedSchemeCode = calcSchemeCode,
                    preselectedIsSip = calcIsSip,
                    onConsumePreselection = { calcSchemeCode = null }
                )
            }
            composable(BottomTab.Portfolio.route) {
                PortfolioScreen(
                    repository = repository,
                    preselectedSchemeCode = portfolioSchemeCode,
                    onConsumePreselection = { portfolioSchemeCode = null },
                    onOpenScheme = { code -> navController.navigate("scheme/$code") },
                    onShowMessage = ::showMessage
                )
            }
            composable("rankings") {
                CategoryRankingsScreen(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onOpenScheme = { code -> navController.navigate("scheme/$code") },
                    onGoToSync = { navController.navigate("sync") }
                )
            }
            composable("sync") {
                SyncScreen(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onShowMessage = ::showMessage
                )
            }
            composable(
                route = "scheme/{code}",
                arguments = listOf(navArgument("code") { type = NavType.IntType })
            ) { entry ->
                val code = entry.arguments?.getInt("code") ?: return@composable
                SchemeDetailScreen(
                    schemeCode = code,
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onOpenScheme = { siblingCode -> navController.navigate("scheme/$siblingCode") },
                    onOpenCalculator = { schemeCode, isSip ->
                        calcSchemeCode = schemeCode
                        calcIsSip = isSip
                        navigateToTab(BottomTab.Tools.route)
                    },
                    onAddToPortfolio = { schemeCode ->
                        portfolioSchemeCode = schemeCode
                        navigateToTab(BottomTab.Portfolio.route)
                    },
                    onGoToSync = { navController.navigate("sync") },
                    onShowMessage = ::showMessage
                )
            }
        }
    }
}
