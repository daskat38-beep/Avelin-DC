package com.example.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.chat.ChatScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.studio.RenderStudioScreen
import com.example.ui.workspace.WorkspaceScreen
import kotlinx.serialization.Serializable

@Serializable
data class ChatRoute(
    val conversationId: String? = null,
    val projectId: String? = null
)

@Serializable
data object WorkspacesRoute

@Serializable
data object SettingsRoute

@Serializable
data object SkillsRoute

@Serializable
data class RenderStudioRoute(
    val initialPrompt: String? = null,
    val initialJson: String? = null
)

@Composable
fun CodexNavGraph() {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = ChatRoute()
    ) {
        composable<ChatRoute> { backStackEntry ->
            val args = backStackEntry.toRoute<ChatRoute>()
            ChatScreen(
                initialConversationId = args.conversationId,
                initialProjectId = args.projectId,
                onOpenWorkspaces = { navController.navigate(WorkspacesRoute) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenSkills = { navController.navigate(SkillsRoute) },
                onOpenRenderStudio = { prompt, json ->
                    navController.navigate(RenderStudioRoute(initialPrompt = prompt, initialJson = json))
                }
            )
        }

        composable<WorkspacesRoute> {
            WorkspaceScreen(
                onBack = { navController.popBackStack() },
                onOpenProjectChat = { projectId, conversationId ->
                    navController.navigate(
                        ChatRoute(conversationId = conversationId, projectId = projectId)
                    ) {
                        popUpTo<ChatRoute> { inclusive = true }
                    }
                }
            )
        }

        composable<SettingsRoute> {
            SettingsScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable<SkillsRoute> {
            com.example.ui.skills.SkillsStudioScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable<RenderStudioRoute> { backStackEntry ->
            val args = backStackEntry.toRoute<RenderStudioRoute>()
            RenderStudioScreen(
                initialPrompt = args.initialPrompt,
                initialJson = args.initialJson,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
