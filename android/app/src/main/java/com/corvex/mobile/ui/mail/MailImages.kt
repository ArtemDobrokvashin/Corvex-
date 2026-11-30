package com.corvex.mobile.ui.mail

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.corvex.mobile.data.mail.MailImageLoader
import com.corvex.mobile.ui.theme.CorvexColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Картинки письма.
 *
 * Отправитель вставляет их по URL, и по умолчанию мы их не грузим: запрос
 * уходит на чужой сервер и сообщает, что письмо открыли, когда и с какого
 * IP. Это не теория — так работают почти все рассылки.
 *
 * Поэтому сначала показывается кнопка «Показать картинки». Нажатие — это
 * осознанное «я доверяю этому отправителю», как в Gmail. После нажатия
 * картинки грузятся по одной и кэшируются в памяти.
 */
@Composable
fun MailImage(
    url: String,
    loader: MailImageLoader,
    allowed: Boolean,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url, allowed) {
        if (!allowed || bitmap != null) return@LaunchedEffect
        failed = false
        // Сеть уже уходит в IO внутри загрузчика; декодирование — тоже
        // тяжёлая операция, поэтому и оно в фоне: письмо с десятью картинками
        // не должно заставлять интерфейс замирать.
        val result = loader.load(url).mapCatching { bytes ->
            withContext(Dispatchers.IO) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Не удалось разобрать картинку")
            }
        }
        bitmap = result.getOrNull()
        failed = bitmap == null
    }

    val decoded = bitmap
    when {
        decoded != null -> {
            // Мелкая картинка (логотип, иконка) не должна занимать всю
            // ширину: растянутый логотип и выглядел как «съехавшая» вёрстка.
            // Крупная — во всю ширину, с сохранением пропорций.
            val isSmall = decoded.width <= SMALL_MAX_SIDE && decoded.height <= SMALL_MAX_SIDE
            // Предел высоты для крупной картинки обязателен: без него фото
            // 3000×4000 растягивалось на несколько экранов — ровно то, на что
            // жаловался человек («картинки огромные»).
            Image(
                bitmap = decoded.asImageBitmap(),
                contentDescription = null,
                modifier = if (isSmall) {
                    modifier.heightIn(max = 56.dp)
                } else {
                    modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .aspectRatio(decoded.width.toFloat() / decoded.height.toFloat())
                },
                // Fit, а не Fill: логотип не должен растягиваться в полосу.
                contentScale = ContentScale.Fit
            )
        }
        failed -> Placeholder(
            text = "Картинка не загрузилась",
            modifier = modifier,
            icon = { Icon(Icons.Filled.BrokenImage, null, tint = CorvexColors.Faint) }
        )
        else -> Placeholder(
            text = if (allowed) "Загрузка картинки…" else "Картинка скрыта",
            modifier = modifier,
            icon = { Icon(Icons.Outlined.Image, null, tint = CorvexColors.LineControl) }
        )
    }
}

@Composable
private fun Placeholder(
    text: String,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(3f)
            .background(CorvexColors.Chrome, RoundedCornerShape(8.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        icon()
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = CorvexColors.Faint
        )
    }
}

/**
 * Плашка «Показать картинки».
 *
 * Формулировка объясняет, что произойдёт, а не просто командует: человек
 * должен понимать, что нажатие отправит запрос отправителю.
 */
@Composable
fun ShowImagesBanner(
    onShow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = CorvexColors.BadgeInfoBg,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = "Картинки скрыты",
                style = MaterialTheme.typography.labelMedium,
                color = CorvexColors.Ink
            )
            Text(
                text = "Отправитель узнает, что вы открыли письмо, если картинки загрузятся.",
                style = MaterialTheme.typography.bodySmall,
                color = CorvexColors.InkSoft
            )
            TextButton(onClick = onShow) { Text("Показать картинки") }
        }
    }
}

/**
 * Ссылки на картинки из HTML.
 *
 * Два источника: очевидный `<img src>` и `background-image` в письмах,
 * свёрстанных таблицами, — там картинка часто задана стилем ячейки, и без
 * этого письма от банков остаются без логотипа.
 */
internal object HtmlImages {

    private val imgTag = Regex("""(?i)<img\s[^>]*src\s*=\s*["']([^"']+)["']""")
    private val background = Regex("""(?i)background-image\s*:\s*url\(\s*['"]?([^'")]+)""")

    fun urls(html: String): List<String> = buildList {
        imgTag.findAll(html).forEach { add(it.groupValues[1]) }
        background.findAll(html).forEach { add(it.groupValues[1]) }
    }
        .map { it.trim() }
        .filter { it.startsWith("http://") || it.startsWith("https://") }
        // cid: и data: — встроенные картинки, их грузить не нужно и нечем.
        .distinct()
}

/** Совпадает с порогом в загрузчике: до 200 px по стороне — мелкая картинка. */
private const val SMALL_MAX_SIDE = 200
