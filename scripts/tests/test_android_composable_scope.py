"""Guard: @Composable не вызывается вне @Composable.

Это первая ошибка, которую нашла настоящая компиляция:

    WebShellScreen.kt:235 @Composable invocations can only happen from
    the context of a @Composable function

`isSystemInDarkTheme()` вызывался внутри `remember { WebView(context).apply { ... } }`
— обычного лямбда-блока без Compose-контекста. `tree-sitter` такое не видит
(синтаксис верный), а CI Android не запускался, поэтому ошибка жила в `main`.

Здесь проверяется, что вызовы Compose-функций (кроме `remember`, `rememberX`)
стоят до `remember {` в теле экрана, а не внутри его блоков. Это не полноценный
анализ областей видимости — но именно этот класс ошибки он ловит, а остальное
поймает первая настоящая сборка.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SCREEN = ROOT / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'shell' / 'WebShellScreen.kt'

# Функции Compose, которые нельзя звать в обычной лямбде.
COMPOSABLE_CALLS = (
    'isSystemInDarkTheme()',
    'stringResource(',
    'LocalContext.current',
    'rememberCoroutineScope()',
)


class ComposableScopeTest(unittest.TestCase):
    def test_no_composable_calls_inside_remember(self):
        # Тело блока — строки до закрывающей скобки на уровне объявления.
        # Проверено на старом файле: он находил ровно тот блок, на который
        # указал компилятор, и ноль после правки.
        for path in sorted((ROOT / 'android' / 'app' / 'src' / 'main' / 'java').rglob('*.kt')):
            text = path.read_text(encoding='utf-8')
            for match in re.finditer(r'\bremember\w*\s*(\([^)]*\))?\s*\{\n', text):
                body = []
                for line in text[match.end():].splitlines():
                    indent = len(line) - len(line.lstrip())
                    if line.strip().startswith('}') and indent <= 4:
                        break
                    body.append(line)
                block = '\n'.join(body)
                for call in COMPOSABLE_CALLS:
                    self.assertNotIn(
                        call, block,
                        f'{path.name}: {call} внутри remember {{ }} — нужен @Composable-контекст'
                    )

    def test_theme_is_read_before_webview_is_created(self):
        # Страховка на конкретный случай: значение темы должно быть вычислено
        # до `remember(webViewGeneration)`, а не внутри него.
        text = SCREEN.read_text(encoding='utf-8')
        dark_at = text.index('val dark = isSystemInDarkTheme()')
        webview_at = text.index('val webView = remember(webViewGeneration)')
        self.assertLess(dark_at, webview_at)


if __name__ == '__main__':
    unittest.main()
