package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.VideoSettings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.configureAppCheck
import com.example.ui.StoryStudioViewModel
import com.example.ui.screens.HomeStudioScreen
import com.example.ui.screens.RenderQueueScreen
import com.example.ui.screens.SceneEditorScreen
import com.example.ui.screens.VideoPlayerScreen
import com.example.ui.theme.StoryStudioTheme

private const val ROUTE_STUDIO = "studio"
private const val ROUTE_SCENES = "scenes"
private const val ROUTE_QUEUE = "queue"
private const val ROUTE_PLAYER = "player"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val viewModel: StoryStudioViewModel = viewModel()
            val isDark by viewModel.isDarkTheme.collectAsStateWithLifecycle()

            StoryStudioTheme(darkTheme = isDark) {
                StoryStudioAppShell(viewModel = viewModel, isDark = isDark)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoryStudioAppShell(
    viewModel: StoryStudioViewModel,
    isDark: Boolean
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_STUDIO

    val project by viewModel.project.collectAsStateWithLifecycle()
    val promptGenState by viewModel.promptGenState.collectAsStateWithLifecycle()
    val queueProgress by viewModel.queueProgress.collectAsStateWithLifecycle()
    val isPreviewingVoice by viewModel.isPreviewingVoice.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showAdaptersSheet by remember { mutableStateOf(false) }

    LaunchedEffect(toastMessage) {
        toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    val isExpandedWidth = LocalConfiguration.current.screenWidthDp >= 700

    val navItems = remember {
        listOf(
            Triple(ROUTE_STUDIO, "Studio", Icons.Default.AutoAwesome),
            Triple(ROUTE_SCENES, "Scenes", Icons.Default.ListAlt),
            Triple(ROUTE_QUEUE, "Queue", Icons.Default.VideoSettings),
            Triple(ROUTE_PLAYER, "Player", Icons.Default.SmartDisplay)
        )
    }

    fun navigateSingleTop(route: String) {
        navController.navigate(route) {
            popUpTo(ROUTE_STUDIO) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "StoryStudio AI",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAdaptersSheet = true },
                        modifier = Modifier.testTag("adapters_info_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = "Engine Adapters"
                        )
                    }
                    IconButton(
                        onClick = viewModel::toggleDarkTheme,
                        modifier = Modifier.testTag("theme_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = if (isDark) "Switch to Light Studio" else "Switch to Dark Studio"
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            if (!isExpandedWidth) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    windowInsets = WindowInsets.navigationBars
                ) {
                    navItems.forEach { (route, label, icon) ->
                        NavigationBarItem(
                            selected = currentRoute == route,
                            onClick = { navigateSingleTop(route) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("nav_$route")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isExpandedWidth) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    navItems.forEach { (route, label, icon) ->
                        NavigationRailItem(
                            selected = currentRoute == route,
                            onClick = { navigateSingleTop(route) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("rail_$route")
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_STUDIO
                ) {
                    composable(ROUTE_STUDIO) {
                        HomeStudioScreen(
                            project = project,
                            promptGenState = promptGenState,
                            isPreviewingVoice = isPreviewingVoice,
                            viewModel = viewModel,
                            onOpenSceneEditor = { navigateSingleTop(ROUTE_SCENES) },
                            onStartFullGeneration = {
                                viewModel.startFullVideoGeneration {
                                    navigateSingleTop(ROUTE_QUEUE)
                                }
                            }
                        )
                    }
                    composable(ROUTE_SCENES) {
                        SceneEditorScreen(
                            project = project,
                            viewModel = viewModel,
                            onGenerateFullVideo = {
                                viewModel.startFullVideoGeneration {
                                    navigateSingleTop(ROUTE_QUEUE)
                                }
                            },
                            onBackToStudio = { navigateSingleTop(ROUTE_STUDIO) }
                        )
                    }
                    composable(ROUTE_QUEUE) {
                        RenderQueueScreen(
                            project = project,
                            queueProgress = queueProgress,
                            viewModel = viewModel,
                            onOpenVideoPlayer = { navigateSingleTop(ROUTE_PLAYER) },
                            onBackToStudio = { navigateSingleTop(ROUTE_STUDIO) }
                        )
                    }
                    composable(ROUTE_PLAYER) {
                        VideoPlayerScreen(
                            project = project,
                            viewModel = viewModel,
                            onBackToStudio = { navigateSingleTop(ROUTE_STUDIO) }
                        )
                    }
                }
            }
        }
    }

    if (showAdaptersSheet) {
        val statuses = remember(showAdaptersSheet) { viewModel.getAdapterStatuses() }
        ModalBottomSheet(onDismissRequest = { showAdaptersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Modular Engine & .env Adapters",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "Built-in AI and MP4 stitching run out of the box. Optional third-party keys can be added in AI Studio Secrets (.env).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                statuses.forEach { adapter ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(
                            1.dp,
                            if (adapter.isActiveDefault) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = adapter.name,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "${adapter.category} • ${adapter.detail}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (adapter.isActiveDefault) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else if (adapter.isConfigured) {
                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ) {
                                Text(
                                    text = when {
                                        adapter.isActiveDefault -> "Active"
                                        adapter.isConfigured -> "Ready"
                                        else -> "Optional"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (adapter.isActiveDefault) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
