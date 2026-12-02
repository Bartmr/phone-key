package com.bartmr.phonekey

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.bartmr.phonekey.PhoneKeyApplication
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.keys.ui.KeyCreateScreen
import com.bartmr.phonekey.keys.ui.KeyDetailScreen
import com.bartmr.phonekey.keys.ui.KeyListScreen
import com.bartmr.phonekey.settings.SettingsRepository
import com.bartmr.phonekey.settings.ui.SettingsScreen
import com.bartmr.phonekey.ui.theme.PhoneKeyTheme

class MainActivity : AppCompatActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted: Boolean ->
        if (!granted) {
            Log.w(
                TAG,
                "POST_NOTIFICATIONS permission denied; signing approval notifications will not be shown",
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermission()

        val app = application as PhoneKeyApplication
        val repository = app.repository
        val settings = app.settings
        val httpServer = app.httpServer

        enableEdgeToEdge()
        setContent {
            PhoneKeyTheme {
                AppNavHost(
                    repository = repository,
                    settings = settings,
                    onPortChanged = { httpServer.restart() },
                )
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}

@Composable
fun AppNavHost(
    repository: KeysRepository,
    settings: SettingsRepository,
    onPortChanged: () -> Boolean,
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = "key_list",
    ) {
        composable("key_list") {
            KeyListScreen(
                repository = repository,
                navController = navController,
            )
        }
        composable("key_create") {
            KeyCreateScreen(
                repository = repository,
                navController = navController,
            )
        }
        composable(
            route = "key_detail?id={id}",
            arguments = listOf(
                navArgument("id") {
                    type = NavType.StringType
                }
            ),
        ) { backStackEntry ->
            val id = requireNotNull(backStackEntry.arguments?.getString("id")) {
                "key_detail route is missing the required 'id' argument"
            }
            KeyDetailScreen(
                repository = repository,
                navController = navController,
                id = id,
            )
        }
        composable("settings") {
            SettingsScreen(
                settings = settings,
                navController = navController,
                onPortChanged = onPortChanged,
            )
        }
    }
}