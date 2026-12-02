package com.corvex.mobile.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.corvex.mobile.ui.theme.CorvexColors
import com.corvex.mobile.ui.theme.CorvexDarkColors

/**
 * Нативная оболочка: нижняя навигация вокруг веб-экрана.
 *
 * <p>Почему панель нативная, а не из веба. В браузере нижняя панель — это
 * `position: fixed` внутри страницы, и она попадает под системную панель
 * жестов, если веб не знает про `safe-area-inset`. В приложении отступы
 * (insets) знает Compose, поэтому панель живёт здесь и не спорит с системой.</p>
 *
 * <p>Состав и порядок — как в `frontend/src/app/AppShell.tsx`: Почта, Чаты,
 * Календарь, Файлы, Админ. Активный цвет `#1D63ED`, неактивный — приглушённый
 * серый, высота 56 dp: те же значения, что в вебе на телефоне, иначе две
 * версии одного продукта выглядят разными приложениями.</p>
 *
 * <p>Каждый раздел — отдельный `WebShellScreen` со своим WebView. Смена
 * раздела уничтожает предыдущий (`key(current)` → `DisposableEffect` →
 * `destroy()`): держать пять живых WebView на телефоне дороже, чем
 * перезагрузить страницу, а чат внутри держит WebSocket. Плата — при
 * возврате в раздел страница грузится заново и прокрутка не сохраняется;
 * это осознанный обмен, а не недосмотр.</p>
 */
@Composable
fun ShellNavHost(
    serverUrl: String,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Выбор файла для «скрепки». Живёт в Activity, а не здесь: результат
     * приходит в её `onActivityResult`, и переживать пересоздание
     * Compose-дерева объекту незачем.
     */
    fileChooser: ShellFileChooser? = null,
    /** Refresh-cookie нативного входа — чтобы веб не просил войти заново. */
    sessionCookie: ShellSession.ShellCookie? = null,
    /** Файлы, присланные из другого приложения (`content://`). */
    sharedFileUris: List<String>? = null,
    /** Вызывается, когда файлы переданы в страницу и их можно забыть. */
    onSharedFilesConsumed: () -> Unit = {}
) {
    // Раздел хранится именем, а не enum: так он переживает восстановление
    // после смерти процесса и не ломается при переименовании константы.
    //
    // Присланный файл открывает «Файлы»: там веб-клиент умеет загружать его в
    // хранилище. Это стартовое значение, а не эффект: эффект отрабатывает уже
    // после первого кадра, и человек успевает увидеть, как приложение
    // «прыгает» из почты в файлы. Без файлов стартовый раздел прежний — почта.
    var sectionName by rememberSaveable {
        mutableStateOf(
            if (sharedFileUris.isNullOrEmpty()) ShellSection.MAIL.name else ShellSection.FILES.name
        )
    }
    val current = ShellSection.entries.firstOrNull { it.name == sectionName } ?: ShellSection.MAIL

    // Тёмная тема: нативные элементы вокруг WebView обязаны совпадать с
    // тем, что рисует веб (он переключается сам, по data-theme). Иначе
    // панель и экран ошибки светятся белым на тёмном клиенте.
    val dark = isSystemInDarkTheme()
    val canvas = if (dark) CorvexDarkColors.Canvas else CorvexColors.Canvas
    val chrome = if (dark) CorvexDarkColors.Chrome else CorvexColors.Chrome
    val accent = if (dark) CorvexDarkColors.Accent else CorvexColors.Accent
    val faint = if (dark) CorvexDarkColors.Faint else CorvexColors.Faint

    Scaffold(
        containerColor = canvas,
        bottomBar = {
            NavigationBar(
                modifier = Modifier.height(56.dp),
                containerColor = chrome,
                tonalElevation = 0.dp
            ) {
                ShellSection.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == current,
                        onClick = { sectionName = item.name },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = {
                            Text(
                                text = item.label,
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = accent,
                            selectedTextColor = accent,
                            indicatorColor = if (dark) CorvexDarkColors.AccentSoft else CorvexColors.AccentSoft,
                            unselectedIconColor = faint,
                            unselectedTextColor = faint
                        )
                    )
                }
            }
        }
    ) { padding ->
        // «Назад» в разделе возвращает в почту, а не закрывает приложение:
        // человек, ушедший в чат с нижней панели, ждёт возврата туда же.
        // Внутри раздела приоритет у истории WebView — её обработчик
        // объявлен глубже (в WebShellScreen) и потому срабатывает первым.
        BackHandler(enabled = current != ShellSection.MAIL) {
            sectionName = ShellSection.MAIL.name
        }
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
                // consumeWindowInsets обязателен перед imePadding: иначе
                // padding(padding) уже отнял высоту нижней панели, а imePadding
                // отнимет её ещё раз (высота IME включает системную навигацию),
                // и над клавиатурой появится пустая полоса.
                .consumeWindowInsets(padding)
                // На targetSdk 35 окно не сжимается под клавиатуру само:
                // insets приходят, но применить их должна разметка. Без этого
                // поле ввода письма в веб-клиенте уезжает под клавиатуру.
                .imePadding()
        ) {
            // key(current): при смене раздела старый WebView уничтожается
            // через DisposableEffect, иначе их накопилось бы пять.
            key(current) {
                WebShellScreen(
                    serverUrl = serverUrl,
                    path = current.path,
                    onLogout = onLogout,
                    modifier = Modifier.weight(1f),
                    fileChooser = fileChooser,
                    sessionCookie = sessionCookie,
                    sharedFileUris = if (current == ShellSection.FILES) sharedFileUris else null,
                    onSharedFilesConsumed = onSharedFilesConsumed
                )
            }
        }
    }
}

/**
 * Разделы приложения — ровно те же пять, что в нижней панели веба.
 *
 * <p>`path` — адрес раздела в веб-клиенте, взятый из `AppShell.tsx`
 * (`to="/mail"`, `to="/chat"`, `to="/calendar"`, `to="/files"`,
 * `to="/admin"`). Свой WebView на раздел открывает именно его.</p>
 */
enum class ShellSection(val label: String, val path: String, val icon: ImageVector) {
    MAIL("Почта", "/mail", Icons.Filled.Mail),
    CHAT("Чаты", "/chat", Icons.AutoMirrored.Filled.Chat),
    CALENDAR("Календарь", "/calendar", Icons.Filled.CalendarMonth),
    // Адрес тот же, что у приёма файлов из другого приложения: два разных
    // «/files» разошлись бы молча.
    FILES("Файлы", ShellShare.FILES_PATH, Icons.Filled.Folder),
    ADMIN("Админ", "/admin", Icons.Filled.Shield)
}

/**
 * Показывать ли веб-оболочку для текущей учётной записи.
 *
 * <p>Вынесено из Activity в чистую функцию: это решение можно проверить
 * юнит-тестом, а в `MainActivity` оно проверялось бы только запуском на
 * телефоне.</p>
 *
 * <p>Логика: оболочка нужна, когда есть сервер Corvex и вход был в него.
 * Для внешнего ящика (mail.ru, Gmail через IMAP) веб-клиента нет — там
 * остаётся нативный список писем.</p>
 */
object HasWebServer {

    /**
     * Признак IMAP-ящика — адрес сервера вроде `imaps://imap.mail.ru`.
     *
     * <p>Почему это отдельное условие. В `AuthRepository` адрес сервера
     * записывается при входе и до правки оставался от предыдущей учётной
     * записи: человек входил в IMAP-ящик, затем в сервер Corvex, а тип
     * учётной записи не менялся (`accountType` выставлял только IMAP-путь).
     * Проверка по одному `accountType` поэтому приводила на нативный экран
     * писем вместо оболочки. Чужая схема адреса — достаточный признак, что
     * это не веб-сервер.</p>
     */
    private val NON_WEB_SCHEMES = listOf("imap://", "imaps://", "smtp://", "smtps://")

    fun of(serverUrl: String?, accountType: String?): Boolean {
        if (serverUrl.isNullOrBlank()) {
            return false
        }
        val url = serverUrl.trim()
        if (NON_WEB_SCHEMES.any { url.startsWith(it, ignoreCase = true) }) {
            return false
        }
        // Пустой accountType — старые установки: считаем входом в Corvex.
        return accountType.isNullOrBlank() || accountType.equals("CORVEX", ignoreCase = true)
    }

    fun of(tokenStore: com.corvex.mobile.data.security.TokenStore): Boolean =
        of(tokenStore.serverUrl, tokenStore.accountType)
}
