"""Guard: типовые ошибки Kotlin, которые видно без компилятора.

Компилятора Android в песочнице нет, и `tree-sitter` проверяет только разбор
(скобки, ключевые слова), но не типы. Здесь те случаи, которые уже случались и
которые синтаксически валидны, то есть проходят `tree-sitter` и не проходят
`kotlinc`:

1. `List<String?>` передаётся туда, где ждут `List<String>?` — именно так
   `displayName(): String?` и `ShellSharePayload.of(..., List<String>?)`
   разошлись после правки;
2. `Set<String>: MutableSet<String>` как у `SharedPreferences.getStringSet`,
   передаётся туда, где ждут `MutableSet<String>`.

Первое нашлось чтением, второе — знанием сигнатуры Android. Оба ловятся
компилятором, но только тогда, когда сборка вообще запускается.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SHELL = ROOT / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'corvex' / 'mobile'


def read(path: Path) -> str:
    return path.read_text(encoding='utf-8')


class KotlinTypeTest(unittest.TestCase):
    def test_nullable_names_are_not_passed_as_strict_list(self):
        # `uris.map { displayName(...) }` даёт List<String?>, а `of` ждёт
        # List<String>?: без явного схлопывания это не компилируется.
        screen = read(SHELL / 'ui' / 'shell' / 'WebShellScreen.kt')
        self.assertNotRegex(
            screen,
            r'ShellSharePayload\.of\([^)]*,\s*names\s*\)',
            '`names` из displayName — List<String?>; схлопывайте null явно'
        )

    def test_shared_preferences_set_is_copied(self):
        # getStringSet отдаёт ту же коллекцию, что лежит в памяти
        # SharedPreferences, и менять её нельзя. Тип — MutableSet, поэтому
        # нужен явный toSet(): иначе ошибка «type mismatch» на компиляции.
        worker = read(SHELL / 'data' / 'worker' / 'MailSyncWorker.kt')
        # Ищем вызовы, а не упоминания в комментариях: комментарий объясняет
        # причину и не должен краснить тест.
        calls = re.findall(r'^\s+.*\.getStringSet\(.*$', worker, flags=re.M)
        self.assertTrue(calls, 'вызовов getStringSet не найдено — тест ослеп')
        for line in calls:
            if '.toSet()' not in line:
                self.fail(f'getStringSet без toSet(): {line.strip()}')

    def test_pure_logic_has_no_android_imports(self):
        # `android.net.Uri` и ему подобные в JVM-тестах — заглушки, которые
        # бросают «Method not mocked». Пять тестов ShellSharePayload упали
        # именно так. Чистая логика обязана обходиться без Android SDK.
        payload = read(SHELL / 'ui' / 'shell' / 'ShellSharePayload.kt')
        self.assertNotIn('import android.', payload,
                         'чистая логика тянет Android SDK — её не проверить в JVM')

    def test_rejected_download_is_not_resumed(self):
        # Отказ по пределу раньше ничего не останавливал: буфер сбрасывался,
        # следующие куски принимались, и finish() сохранял файл с середины.
        # Человек получал битый файл вместо ошибки.
        bridge = read(SHELL / 'ui' / 'shell' / 'WebShellBridge.kt')
        self.assertIn('private var rejected', bridge)
        self.assertGreaterEqual(bridge.count('if (rejected)'), 2,
                                'нет раннего выхода ни в chunk(), ни в finish()')
        self.assertIn('private fun reject(', bridge)
        # Сообщение о пределе осмысленно и при тестовом пределе: «0 МиБ»
        # в тесте — это не сообщение, а шум.
        self.assertIn('private fun limitMessage()', bridge)
        self.assertIn('байт', bridge)

    def test_concat_test_uses_its_own_limit(self):
        # Тест «файл собирается из нескольких кусков» однажды упал, потому что
        # собирал 4000 байт при пределе 64: он проверял не склейку, а отказ.
        # Предел в тесте должен быть заведомо больше объёма файла.
        test = read(ROOT / 'android' / 'app' / 'src' / 'test' / 'java' / 'com' /
                    'corvex' / 'mobile' / 'ui' / 'shell' / 'ShellDownloadBridgeTest.kt')
        block = test[test.index('файл собирается из нескольких кусков'):]
        block = block[:block.index('assertTrue(failures.isEmpty())')]
        self.assertIn('bridge(maxBytes =', block,
                      'тест склейки обязан задавать свой предел')

    def test_display_name_returns_nullable(self):
        # Если сигнатура изменится на `String`, схлопывание null станет
        # лишним — и это надо заметить здесь, а не в первом падении сборки.
        share = read(SHELL / 'ui' / 'shell' / 'ShellShare.kt')
        self.assertRegex(share, r'fun displayName\([^)]*\)\s*:\s*String\?')


if __name__ == '__main__':
    unittest.main()
