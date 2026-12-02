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

    def test_display_name_returns_nullable(self):
        # Если сигнатура изменится на `String`, схлопывание null станет
        # лишним — и это надо заметить здесь, а не в первом падении сборки.
        share = read(SHELL / 'ui' / 'shell' / 'ShellShare.kt')
        self.assertRegex(share, r'fun displayName\([^)]*\)\s*:\s*String\?')


if __name__ == '__main__':
    unittest.main()
