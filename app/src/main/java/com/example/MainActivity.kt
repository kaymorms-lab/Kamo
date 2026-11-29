package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.auth.signOut
import com.example.data.BotRepository
import com.example.python.PyBotInterpreter
import com.example.service.BotHostingManager
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BotDetailScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.theme.PyBotTheme
import com.example.ui.viewmodel.BotDetailViewModel
import com.example.ui.viewmodel.DashboardViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_BOT_DETAIL = "bot/{botId}?tab={tab}"

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
  val listener = FirebaseAuth.AuthStateListener { auth -> trySend(auth.currentUser) }
  addAuthStateListener(listener)
  awaitClose { removeAuthStateListener(listener) }
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      PyBotTheme {
        AppNavigation()
      }
    }
  }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
  val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
  val user = currentUser

  if (user == null) {
    AuthScreen(onAuthSuccess = {})
  } else {
    val uid = user.uid
    key(uid) {
      AuthenticatedNavHost(
        currentUserId = uid,
        userEmail = user.email,
      )
    }
  }
}

@Composable
private fun AuthenticatedNavHost(
  currentUserId: String,
  userEmail: String?,
) {
  val navController = rememberNavController()
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }

  NavHost(
    navController = navController,
    startDestination = ROUTE_DASHBOARD,
  ) {
    composable(ROUTE_DASHBOARD) {
      val dashboardViewModel: DashboardViewModel =
        viewModel(
          key = "dashboard_$currentUserId",
          factory =
            viewModelFactory {
              initializer {
                val app =
                  checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                  }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                DashboardViewModel(
                  repository = BotRepository(db),
                  hostingManager = BotHostingManager.getInstance(app),
                  interpreter = PyBotInterpreter(),
                  currentUserId = currentUserId,
                )
              }
            },
        )

      DashboardScreen(
        viewModel = dashboardViewModel,
        userEmail = userEmail,
        onNavigateToBot = { botId, initialTab ->
          navController.navigate("bot/$botId?tab=$initialTab")
        },
        onSignOut = {
          signOut(
            credentialManager = credentialManager,
            scope = scope,
            onBeforeSignOut = {
              BotHostingManager.getInstance(context).stopAllBots()
            },
          )
        },
      )
    }

    composable(
      route = ROUTE_BOT_DETAIL,
      arguments =
        listOf(
          navArgument("botId") { type = NavType.StringType },
          navArgument("tab") {
            type = NavType.IntType
            defaultValue = 0
          },
        ),
    ) { backStackEntry ->
      val botId = backStackEntry.arguments?.getString("botId").orEmpty()
      val initialTab = backStackEntry.arguments?.getInt("tab") ?: 0
      val detailViewModel: BotDetailViewModel =
        viewModel(
          key = "bot_${currentUserId}_$botId",
          factory =
            viewModelFactory {
              initializer {
                val app =
                  checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                  }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                BotDetailViewModel(
                  repository = BotRepository(db),
                  hostingManager = BotHostingManager.getInstance(app),
                  interpreter = PyBotInterpreter(),
                  currentUserId = currentUserId,
                  botId = botId,
                )
              }
            },
        )

      BotDetailScreen(
        viewModel = detailViewModel,
        initialTab = initialTab,
        onNavigateBack = { navController.popBackStack() },
      )
    }
  }
}
