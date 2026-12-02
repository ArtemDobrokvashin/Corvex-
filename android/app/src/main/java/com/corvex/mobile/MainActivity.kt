package com.corvex.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.rememberNavController
import com.corvex.mobile.data.security.TokenStore
import com.corvex.mobile.ui.auth.LoginScreen
import com.corvex.mobile.ui.admin.AdminScreen
import com.corvex.mobile.ui.calendar.CalendarScreen
import com.corvex.mobile.ui.chat.ChatScreen
import com.corvex.mobile.ui.files.FilesScreen
import com.corvex.mobile.ui.home.HomeScreen
import com.corvex.mobile.ui.home.HomeViewModel
import com.corvex.mobile.ui.shell.HasWebServer
import com.corvex.mobile.ui.shell.ShellCookies
import com.corvex.mobile.ui.shell.ShellFileChooser
import com.corvex.mobile.ui.shell.ShellNavHost
import com.corvex.mobile.ui.shell.ShellSession
import com.corvex.mobile.ui.theme.CorvexTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var tokenStore: TokenStore

    /**
     * Выбор файла из веб-оболочки. Один объект на Activity: результат
     * возвращается сюда, а не в Compose, и обязан дойти до того же
     * `ValueCallback`, который WebView ждёт с момента нажатия «скрепки».
     */
    private lateinit var shellFileChooser: ShellFileChooser

    /**
     * Android 13+ требует явного разрешения на уведомления. Спрашиваем при
     * входе: без него фоновая синхронизация работает, но о новом письме
     * человек не узнает — а именно за этим она и нужна.
     */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* отказ не блокирует */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shellFileChooser = ShellFileChooser(this)
        requestNotificationPermissionIfNeeded()
        // Порядок важен. Оболочка — основной путь: она показывает тот же
        // веб-клиент, что и браузер, и не отстаёт от него. Нативные экраны
        // остаются для входа и для внешнего IMAP-ящика (mail.ru, Gmail), где
        // сервера Corvex нет вовсе и веб-клиент открывать нечего.
        val startDestination = when {
            tokenStore.serverUrl.isNullOrBlank() -> "login"
            tokenStore.isLoggedIn() -> "shell"
            else -> "login"
        }

        setContent {
            CorvexTheme {
                val navController = rememberNavController()
                NavHost(navController = navController, startDestination = startDestination) {
                    composable("login") {
                        LoginScreen(
                            onAuthenticated = {
                                // Путь после входа зависит от того, куда вошли:
                                // в сервер Corvex — в веб-оболочку, во внешний
                                // IMAP — в нативный список писем.
                                val target = if (HasWebServer.of(tokenStore)) "shell" else "home"
                                navController.navigate(target) {
                                    popUpTo("login") { inclusive = true }
                                }
                            }
                        )
                    }
                    composable("shell") {
                        // Адрес берём из TokenStore: он уже проверен на входе.
                        val serverUrl = tokenStore.serverUrl.orEmpty()
                        // Читаем один раз на вход в раздел, а не на каждую
                        // рекомпозицию: Keystore — это всё-таки чтение с диска.
                        val sessionCookie = remember { ShellSession.refreshCookie(tokenStore) }
                        ShellNavHost(
                            serverUrl = serverUrl,
                            fileChooser = shellFileChooser,
                            // Нативный вход хранит refresh-cookie в Keystore, а
                            // веб ждёт её в cookie WebView.
                            sessionCookie = sessionCookie,
                            onLogout = {
                                // Веб вышел: стираем токен и cookie, иначе
                                // следующий запуск откроет удалённую сессию.
                                tokenStore.clearAuth()
                                ShellCookies.clear()
                                navController.navigate("login") {
                                    popUpTo("shell") { inclusive = true }
                                }
                            }
                        )
                    }
                    composable("chat") {
                        ChatScreen(onBack = { navController.popBackStack() })
                    }
                    composable("calendar") {
                        CalendarScreen(onBack = { navController.popBackStack() })
                    }
                    composable("files") {
                        FilesScreen(onBack = { navController.popBackStack() })
                    }
                    composable("admin") {
                        AdminScreen(onBack = { navController.popBackStack() })
                    }
                    composable("home") {
                        // Тот же экземпляр ViewModel, что получит HomeScreen:
                        // флаг «есть сервер» читаем из его состояния, а не
                        // заводим второй источник правды.
                        val homeState = hiltViewModel<HomeViewModel>().uiState.collectAsState().value
                        HomeScreen(
                            onLoggedOut = {
                                navController.navigate("login") {
                                    popUpTo("home") { inclusive = true }
                                }
                            },
                            onOpenChat = { navController.navigate("chat") },
                            onOpenCalendar = { navController.navigate("calendar") },
                            onOpenFiles = { navController.navigate("files") },
                            onOpenAdmin = { navController.navigate("admin") },
                            serverFeatures = homeState.serverFeatures
                        )
                    }
                }
            }
        }
    }

    /**
     * Результат выбора файла для «скрепки» из веб-оболочки.
     *
     * <p>Перехватываем только свой код запроса: Activity получает результаты
     * всех своих запусков (включая разрешение на уведомления), и «съесть»
     * чужой результат значит сломать другую функцию.</p>
     */
    @Deprecated("startActivityForResult используется намеренно: FileChooserParams WebView отдаёт сырой Intent")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == ShellFileChooser.REQUEST_CODE &&
            shellFileChooser.onActivityResult(requestCode, resultCode, data)
        ) {
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        // WebView ждёт колбэк выбора файла до ответа: если экран умирает, его
        // нужно закрыть, иначе <input> останется заблокированным.
        if (::shellFileChooser.isInitialized) {
            shellFileChooser.dispose()
        }
        super.onDestroy()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
