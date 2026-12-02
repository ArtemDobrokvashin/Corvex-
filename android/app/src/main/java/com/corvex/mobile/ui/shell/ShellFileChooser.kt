package com.corvex.mobile.ui.shell

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * Выбор файла из веб-клиента.
 *
 * <p>«Скрепка» в интерфейсе — это `<input type="file">`. В браузере клик по
 * нему открывает системный выбор файла, но в WebView этого не происходит
 * само: без {@link WebChromeClient#onShowFileChooser} нажатие не делает
 * ничего. Именно так выглядит «оболочка не работает» — кнопка есть, реакции
 * нет.</p>
 *
 * <p>Класс держит ссылку на {@link ValueCallback} между запуском выбора и
 * возвратом результата. Вызывать колбэк обязательно ровно один раз: если
 * этого не сделать, `<input>` остаётся заблокированным навсегда, и повторное
 * нажатие «скрепки» уже ничего не откроет до перезапуска приложения.</p>
 *
 * <p>Живёт в Activity, а не в Composable: результат приходит в
 * `onActivityResult` активности, и переживать пересоздание Compose-дерева
 * ему не нужно.</p>
 */
class ShellFileChooser(private val activity: Activity) {

    private var pending: ValueCallback<Array<Uri>>? = null
    private var lastRequestCode: Int = REQUEST_CODE

    /**
     * Обработчик для {@link WebChromeClient}. Возвращает `true`, если выбор
     * начат: `false` вернул бы управление WebView, и он показал бы пустоту.
     */
    fun onShowFileChooser(
        webView: WebView?,
        callback: ValueCallback<Array<Uri>>?,
        params: WebChromeClient.FileChooserParams?
    ): Boolean {
        // Предыдущий выбор не завершён (человек нажал «скрепку» дважды) —
        // закрываем старый колбэк отменой, иначе он потеряется навсегда.
        pending?.onReceiveValue(null)
        pending = callback
        lastRequestCode = REQUEST_CODE

        val intent = try {
            params?.createIntent()
        } catch (e: ActivityNotFoundException) {
            null
        } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }

        return try {
            activity.startActivityForResult(
                Intent.createChooser(
                    intent,
                    // Заголовок системного диалога: строка в ресурсах, иначе
                    // приложение не переводится (см. test_android_resources).
                    activity.getString(com.corvex.mobile.R.string.shell_file_picker_title)
                ),
                lastRequestCode
            )
            true
        } catch (e: ActivityNotFoundException) {
            // На устройстве нет файлового менеджера: сообщаем вебу отменой,
            // чтобы `<input>` разблокировался.
            pending?.onReceiveValue(null)
            pending = null
            false
        }
    }

    /**
     * Результат выбора. Возвращает `true`, если запрос был наш и обработан.
     *
     * <p>Проверка по `requestCode` обязательна: Activity получает результаты
     * всех своих запусков (включая, например, запрос разрешений), и
     * «съесть» чужой результат значит сломать другую функцию.</p>
     */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != lastRequestCode) {
            return false
        }
        val callback = pending ?: return true
        pending = null

        if (resultCode != Activity.RESULT_OK) {
            callback.onReceiveValue(null)
            return true
        }

        val uris = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        callback.onReceiveValue(uris)
        return true
    }

    /** Освободить колбэк при уничтожении экрана: иначе WebView держит ссылку. */
    fun dispose() {
        pending?.onReceiveValue(null)
        pending = null
    }

    companion object {
        /**
         * Код запроса. Не пересекается с кодами `MainActivity` (разрешение на
         * уведомления идёт через Activity Result API и своего кода не имеет).
         */
        const val REQUEST_CODE: Int = 4_821
    }
}

/**
 * Отображаемое имя выбранного файла.
 *
 * <p>Не все источники отдают `OpenableColumns.DISPLAY_NAME`, но когда отдают —
 * в письме должно быть осмысленное имя, а не `content://...`. Возвращает
 * `null`, если провайдер имени не знает: угадывать по URI нельзя.</p>
 */
fun displayNameOf(resolver: android.content.ContentResolver, uri: Uri): String? {
    return try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
    } catch (e: Exception) {
        null
    }
}
