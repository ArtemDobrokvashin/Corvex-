"""Guard: «Поделиться файлом → Corvex» остаётся рабочим путём.

`ACTION_SEND` приходит в Activity, а не в страницу. Оболочка обязана:

1. объявить приём `SEND`/`SEND_MULTIPLE` в манифесте — иначе пункта
   «Corvex» нет в меню «Поделиться» вовсе;
2. отфильтровать схемы: `file://` из чужого интента — это произвольный путь
   на диске, `javascript:` в адресе — попытка исполнить код в нашей странице;
3. довести файл до веба: страница слушает событие, а нативная часть знает,
   в какой раздел её открыть.

Плюс отдельная поломка, которую этот приём однажды и создал: вкладка
«Файлы» открывалась всегда в корне, поэтому присланный файл нельзя было
положить в нужную папку — теперь папка приходит адресом `/files?folder=...`.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / 'android' / 'app' / 'src' / 'main'
SHELL = MAIN / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'shell'
MANIFEST = MAIN / 'AndroidManifest.xml'
ACTIVITY = MAIN / 'java' / 'com' / 'corvex' / 'mobile' / 'MainActivity.kt'
FILES_PAGE = ROOT / 'frontend' / 'src' / 'features' / 'files' / 'FilesPage.tsx'


class ShareTargetTest(unittest.TestCase):
    def test_manifest_accepts_shared_files(self):
        manifest = MANIFEST.read_text(encoding='utf-8')
        self.assertIn('android.intent.action.SEND"', manifest)
        self.assertIn('android.intent.action.SEND_MULTIPLE"', manifest)
        # Без DEFAULT система не покажет приложение в меню «Поделиться».
        self.assertGreaterEqual(manifest.count('android.intent.category.DEFAULT'), 2)

    def test_only_content_uris_reach_the_page(self):
        share = (SHELL / 'ShellShare.kt').read_text(encoding='utf-8')
        self.assertIn('content://', share)
        self.assertIn('fun sanitizeUri', share)
        # Отказ — это null, а не «пропустить как есть».
        body = share[share.index('fun sanitizeUri'):]
        body = body[:body.index('\n    }')]
        self.assertIn('return null', body)

    def test_share_reaches_the_web_event(self):
        share = (SHELL / 'ShellShare.kt').read_text(encoding='utf-8')
        page = FILES_PAGE.read_text(encoding='utf-8')
        event = re.search(r"SHARE_EVENT\s*=\s*'([\w-]+)'", page)
        self.assertIsNotNone(event, 'страница не объявляет событие приёма файлов')
        self.assertIn(event.group(1), share, 'нативная часть и веб разошлись в имени события')
        self.assertIn('addEventListener(SHARE_EVENT', page)
        self.assertIn('driveApi.upload', page, 'присланный файл обязан грузиться тем же путём, что и вручную')

    def test_shared_file_can_target_a_folder(self):
        # Приём файла в корень — это не «поделиться в папку». Адрес папки
        # приходит из URL и должен доехать до первого запроса списка.
        page = FILES_PAGE.read_text(encoding='utf-8')
        self.assertIn("searchParams.get('folder')", page)
        self.assertIn('setSearchParams({ folder:', page)

    def test_share_lands_on_the_files_section(self):
        # Два разных «/files» — приём в одном месте, раздел в другом —
        # разошлись бы молча: файл открывал бы раздел, которого нет.
        nav = (SHELL / 'ShellNavHost.kt').read_text(encoding='utf-8')
        self.assertIn('FILES("Файлы", ShellShare.FILES_PATH', nav)
        # Стартовый раздел, а не эффект: эффект виден как «прыжок» из почты.
        self.assertIn('sharedFileUris.isNullOrEmpty()', nav)
        self.assertNotIn('LaunchedEffect(sharedFileUris)', nav)

    def test_page_announces_readiness(self):
        # `ready` приходит, когда React отрисовал оболочку, а раздел «Файлы»
        # может смонтироваться позже. Без сигнала «готов» файл остаётся в
        # очереди нативной стороны навсегда.
        share = (SHELL / 'ShellShare.kt').read_text(encoding='utf-8')
        page = FILES_PAGE.read_text(encoding='utf-8')
        self.assertIn('__corvexShareReady', share)
        self.assertIn('__corvexShareReady', page)

    def test_second_share_is_delivered_without_a_reload(self):
        # Второе «Поделиться» при открытом приложении не перезагружает
        # документ: доставка, привязанная только к onPageFinished, ждала бы
        # следующей навигации.
        screen = (SHELL / 'WebShellScreen.kt').read_text(encoding='utf-8')
        self.assertIn('LaunchedEffect(pendingShare', screen)
        self.assertIn('deliveredShare', screen, 'без отметки о доставке файл уедет дважды')
        self.assertIn('pageLoaded', screen, 'до загрузки документа evaluateJavascript попадает в about:blank')

    def test_activity_reads_the_intent_and_clears_it(self):
        activity = ACTIVITY.read_text(encoding='utf-8')
        self.assertIn('ACTION_SEND_MULTIPLE', activity)
        self.assertIn('EXTRA_STREAM', activity)
        self.assertIn('onNewIntent', activity, 'второе «Поделиться» потеряло бы файлы')
        self.assertIn('onSharedFilesConsumed', activity, 'файлы обязаны забываться после передачи')


if __name__ == '__main__':
    unittest.main()
