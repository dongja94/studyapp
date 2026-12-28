package com.studynote.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

private val colors = lightColorScheme(
    primary = Color(0xFF3F51B5),
    secondary = Color(0xFFFFA000),
    tertiary = Color(0xFF00897B),
)

@Composable
fun StudyNoteApp() {
    MaterialTheme(colorScheme = colors) {
        StoreUpdateCheck()   // 스토어에 더 높은 버전이 있으면 알림
        val nav = rememberNavController()
        NavHost(nav, startDestination = "home") {
            composable("home") {
                HomeScreen(
                    openNote = { nav.navigate("note/$it") },
                    openSession = { nav.navigate("session/$it") },
                    openTimetable = { nav.navigate("timetable") },
                    openSettings = { nav.navigate("settings") },
                    openReview = { nav.navigate("review?session=-1") },
                )
            }
            composable("timetable") { TimetableScreen(onBack = { nav.popBackStack() }) }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
            composable(
                "note/{id}?page={page}",
                arguments = listOf(
                    navArgument("id") { type = NavType.LongType },
                    navArgument("page") { type = NavType.IntType; defaultValue = -1 },
                ),
            ) { e ->
                val id = e.arguments!!.getLong("id")
                NoteScreen(
                    sessionId = id,
                    initialPage = e.arguments!!.getInt("page"),
                    onBack = { nav.popBackStack() },
                    openCamera = { pageId -> nav.navigate("camera/$id?page=${pageId ?: -1L}") },
                    onEnded = {
                        nav.navigate("session/$id") { popUpTo("home") }
                    },
                )
            }
            composable(
                "camera/{id}?page={page}",
                arguments = listOf(
                    navArgument("id") { type = NavType.LongType },
                    navArgument("page") { type = NavType.LongType; defaultValue = -1L },
                ),
            ) { e ->
                CameraScreen(
                    sessionId = e.arguments!!.getLong("id"),
                    pageId = e.arguments!!.getLong("page").takeIf { it > 0 },
                    onDone = { nav.popBackStack() },
                )
            }
            composable("session/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                val id = e.arguments!!.getLong("id")
                SessionDetailScreen(
                    sessionId = id,
                    onBack = { nav.popBackStack() },
                    openNote = { page -> nav.navigate("note/$id?page=$page") },
                    openReview = { nav.navigate("review?session=$id") },
                )
            }
            composable(
                "review?session={session}",
                arguments = listOf(navArgument("session") { type = NavType.LongType; defaultValue = -1L }),
            ) { e ->
                ReviewScreen(sessionId = e.arguments!!.getLong("session"), onBack = { nav.popBackStack() })
            }
        }
    }
}
