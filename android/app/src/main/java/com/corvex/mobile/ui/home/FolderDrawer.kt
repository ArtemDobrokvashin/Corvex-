package com.corvex.mobile.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Drafts
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.corvex.mobile.domain.mail.FolderModel
import com.corvex.mobile.ui.common.MailFormatting
import com.corvex.mobile.ui.theme.CorvexColors

/**
 * Папки в выдвижном ящике — как в Gmail.
 *
 * Раньше папки были полоской чипов над списком. На телефоне это плохо
 * работает: папок у mail.ru больше десяти, полоска уезжала за экран, и
 * нужную приходилось искать горизонтальной прокруткой. В Gmail список папок
 * открывается бутербродом слева и виден целиком — оттуда и форма.
 *
 * Выбранная папка подсвечена «таблеткой» на всю ширину, у каждой — иконка по
 * назначению (входящие, отправленные, корзина), у непрочитанных — счётчик.
 */
@Composable
fun FolderDrawer(
    accountLabel: String,
    folders: List<FolderModel>,
    selectedFolder: String,
    onSelect: (FolderModel) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxHeight()
            .width(300.dp),
        color = CorvexColors.Chrome
    ) {
        Column(modifier = Modifier.fillMaxHeight()) {
            // Шапка: адрес ящика. В Gmail здесь же аватар, но у нас нет
            // аватара аккаунта — только почта.
            Text(
                text = "Почта",
                style = MaterialTheme.typography.titleLarge,
                color = CorvexColors.Ink,
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp)
            )
            Text(
                text = MailFormatting.displayName(accountLabel),
                style = MaterialTheme.typography.bodySmall,
                color = CorvexColors.Faint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(modifier = Modifier.size(12.dp))

            LazyColumn(modifier = Modifier.weight(1f)) {
                // Папка «Несортированные» у mail.ru и подобные контейнеры
                // писем не содержат — открывать их нечего.
                items(folders, key = { it.id }) { folder ->
                    FolderRow(
                        folder = folder,
                        selected = folder.id == selectedFolder,
                        onClick = { onSelect(folder) }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clickable(onClick = onLogout)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "Выйти",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CorvexColors.Danger
                )
            }
        }
    }
}

@Composable
private fun FolderRow(folder: FolderModel, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .fillMaxWidth()
            // Выбранная папка — залитая таблетка, как в Gmail. Рамка или
            // подчёркивание читались бы как ссылка, а не как «вы здесь».
            .background(
                if (selected) CorvexColors.AccentMuted else CorvexColors.Chrome,
                RoundedCornerShape(50)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = iconFor(folder),
            contentDescription = null,
            tint = if (selected) CorvexColors.AccentDark else CorvexColors.Muted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = displayName(folder),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) CorvexColors.AccentDark else CorvexColors.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (folder.unreadCount > 0) {
            Text(
                text = MailFormatting.letters(folder.unreadCount),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) CorvexColors.AccentDark else CorvexColors.Faint
            )
        }
    }
}

/**
 * Иконка по назначению папки.
 *
 * Смотрим сначала на `specialUse` (RFC 6154: `\Inbox`, `\Sent`, `\Trash`), и
 * только потом на имя: у разных провайдеров папка называется «Отправленные»,
 * «Sent», «Sent Items», и угадывать по строке — лотерея.
 */
private fun iconFor(folder: FolderModel): ImageVector {
    val special = folder.specialUse?.lowercase().orEmpty()
    val name = folder.name.lowercase()
    return when {
        special.contains("inbox") || name == "inbox" || name.contains("входящ") -> Icons.Filled.Inbox
        special.contains("sent") || name.contains("отправлен") || name.contains("sent") ->
            Icons.AutoMirrored.Filled.Send
        special.contains("draft") || name.contains("черновик") || name.contains("draft") ->
            Icons.Filled.Drafts
        special.contains("trash") || name.contains("корзин") || name.contains("удалён") ||
            name.contains("удален") || name.contains("trash") -> Icons.Filled.Delete
        special.contains("junk") || name.contains("спам") || name.contains("spam") ->
            Icons.Filled.Warning
        special.contains("flag") || name.contains("помечен") -> Icons.Filled.Star
        name.contains("ремонт") || name.contains("report") -> Icons.Filled.Report
        else -> Icons.Filled.Label
    }
}

/**
 * Человеческое имя папки.
 *
 * Стандартные папки IMAP называются по-английски (`INBOX`, `Sent Items`,
 * `Deleted Messages`), и показывать это в русском интерфейсе — неряшливо.
 * Переводим только известные; остальные оставляем как есть, чтобы не
 * придумывать названия за провайдера.
 */
private fun displayName(folder: FolderModel): String {
    val special = folder.specialUse?.lowercase().orEmpty()
    val name = folder.name.lowercase()
    return when {
        folder.name == "INBOX" -> "Входящие"
        special.contains("sent") || name == "sent" || name == "sent items" -> "Отправленные"
        special.contains("draft") || name == "drafts" || name == "draft" -> "Черновики"
        special.contains("trash") || name == "trash" || name == "deleted messages" -> "Корзина"
        special.contains("junk") || name == "junk" || name == "spam" -> "Спам"
        special.contains("archive") || name == "archive" -> "Архив"
        else -> folder.name
    }
}
