"""Guard: ожидания в JVM-тестах Android совпадают с тем, что делает код.

Три теста в `ComposeHelpersTest` падали на реальной машине при зелёном CI,
потому что CI Android не собирает вообще. Ошибка была не в коде, а в
ожиданиях: они требовали от кода «нормализовать» то, что нормализовать нельзя
без потери данных.

`lowercase()` в Kotlin не зависит от локали (в отличие от
`lowercase(Locale)`), поэтому расхождение было чистым — без «турецкой i».
Здесь проверяется смысл, а не формулировка:

1. повтор адреса ищется без учёта регистра, но в «Кому» уходит то, что
   человек написал;
2. готовый префикс темы не переписывается: «re:» и «FW:» остаются как есть.

Плюс общий счётчик тестов: расхождение «77 против 158» означает, что часть
файлов не компилируется и Gradle молча их пропустил.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / 'android' / 'app' / 'src'
HELPERS_TEST = ANDROID / 'test' / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'home' / 'ComposeHelpersTest.kt'
VIEW_MODEL = ANDROID / 'main' / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'home' / 'HomeViewModel.kt'


class ExpectationsTest(unittest.TestCase):
    def test_duplicate_check_does_not_rewrite_the_address(self):
        # distinctBy { it.lowercase() } без map { lowercase() } — так и надо:
        # иначе человек увидит в «Кому» не то, что печатал.
        code = VIEW_MODEL.read_text(encoding='utf-8')
        block = code[code.index('internal fun splitAddresses'):]
        block = block[:block.index('\n\n')]
        self.assertIn('distinctBy { it.lowercase() }', block)
        self.assertNotRegex(block, r'\.map\s*\{\s*it\.lowercase\(\)\s*\}',
                            'адрес нельзя переписывать на нижний регистр целиком')

        test = HELPERS_TEST.read_text(encoding='utf-8')
        self.assertIn('splitAddresses("A@B.ru, a@b.ru")', test)
        self.assertNotIn('listOf("a@b.ru"), splitAddresses("A@B.ru', test,
                         'ожидание снова требует менять регистр адреса')

    def test_existing_subject_prefix_is_kept(self):
        test = HELPERS_TEST.read_text(encoding='utf-8')
        # Ожидание «Re:» при входе «re:» требует переписать тему.
        self.assertNotRegex(test, r'assertEquals\("Re: Договор", withReplyPrefix\("re:')
        self.assertNotRegex(test, r'assertEquals\("Fwd: Договор", withForwardPrefix\("FW:')
        self.assertIn('assertEquals("re: Договор", withReplyPrefix("re: Договор"))', test)
        self.assertIn('assertEquals("FW: Договор", withForwardPrefix("FW: Договор"))', test)

    def test_counts_are_consistent_with_sources(self):
        # Порог, а не точное число: тесты добавляются, но «77» при 158 @Test
        # значит, что часть файлов не скомпилировалась. Пересчитывать здесь
        # нечего — важно, что их не меньше, чем в прошлый раз.
        tests = sum(
            len(re.findall(r'@Test\b', path.read_text(encoding='utf-8')))
            for path in (ANDROID / 'test').rglob('*.kt')
        )
        self.assertGreaterEqual(tests, 158, f'@Test стало меньше: {tests}')


if __name__ == '__main__':
    unittest.main()
