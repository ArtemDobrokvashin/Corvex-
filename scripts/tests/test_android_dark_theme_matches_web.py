"""Guard: the native palette stays identical to the web dark theme.

The hybrid shell shows a dark web client inside a WebView, with native chrome
around it (bottom bar, error screen, window background before the first frame).
If the native colours drift from `[data-theme="dark"]` in
`frontend/src/index.css`, the phone flashes white between sections and looks
like a different product.

This test compares the *values*, not the intent: every dark colour used by the
Android theme must appear verbatim in the web stylesheet or the Tailwind config.
Nothing here renders anything — it only catches the copy that was edited on one
side.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
CSS = (ROOT / 'frontend/src/index.css').read_text(encoding='utf-8')
KOTLIN = ROOT / 'android/app/src/main/java/com/corvex/mobile/ui/theme/DarkColors.kt'
COLORS_XML = ROOT / 'android/app/src/main/res/values/colors.xml'
NIGHT_THEME = ROOT / 'android/app/src/main/res/values-night/themes.xml'


TAILWIND = (ROOT / 'frontend/tailwind.config.js').read_text(encoding='utf-8')


def web_dark_tokens() -> dict[str, str]:
    """Все цвета, из которых приложение имеет право брать тёмные значения.

    Не только `[data-theme="dark"]`: боковая панель в вебе задана
    фиксированными токенами Tailwind и в тёмной теме не меняется.
    """
    block = CSS.split('[data-theme="dark"] {', 1)[1].split('}', 1)[0]
    tokens = dict(re.findall(r'--corvex-([\w-]+):\s*(#[0-9a-fA-F]{6})\s*;', block))
    tokens['tailwind'] = TAILWIND
    return tokens


class DarkThemeParityTest(unittest.TestCase):
    def test_kotlin_dark_palette_uses_web_values(self):
        tokens = web_dark_tokens()
        source = KOTLIN.read_text(encoding='utf-8')
        pairs = re.findall(r'val (\w+) = Color\(0xFF([0-9A-Fa-f]{6})\)', source)
        self.assertGreaterEqual(len(pairs), 10, 'палитра подозрительно мала')
        web_values = {v.lower().lstrip('#') for v in tokens.values() if v.startswith('#')}
        # Кнопка «опасно» встречается в палитре Tailwind (danger), а не в теме.
        web_values |= {c.lower().lstrip('#') for c in re.findall(r"danger:\s*'(#[0-9a-fA-F]{6})'", TAILWIND)}
        # Фиксированные токены Tailwind (сайдбар одинаков в обеих темах).
        web_values |= {c.lower().lstrip('#') for c in re.findall(r"'(#[0-9a-fA-F]{6})'", TAILWIND)}
        for name, value in pairs:
            self.assertIn(
                value.lower(), web_values,
                f'CorvexDarkColors.{name} = #{value} нет в [data-theme="dark"]: палитры разошлись',
            )

    def test_window_background_is_dark_at_night(self):
        night = NIGHT_THEME.read_text(encoding='utf-8')
        self.assertIn('corvex_canvas_dark', night)
        self.assertIn('corvex_chrome_dark', night)
        # Светлые цвета в night-теме — это белая вспышка при холодном старте.
        self.assertNotIn('@color/corvex_canvas<', night)
        self.assertIn('android:windowLightStatusBar">false', night)
        colors = COLORS_XML.read_text(encoding='utf-8')
        self.assertIn('name="corvex_canvas_dark"', colors)
        self.assertIn('name="corvex_chrome_dark"', colors)

    def test_shell_uses_the_dark_palette(self):
        shell = ROOT / 'android/app/src/main/java/com/corvex/mobile/ui/shell'
        nav = (shell / 'ShellNavHost.kt').read_text(encoding='utf-8')
        screen = (shell / 'WebShellScreen.kt').read_text(encoding='utf-8')
        self.assertIn('isSystemInDarkTheme()', nav)
        self.assertIn('CorvexDarkColors', nav)
        # Фон WebView до отрисовки страницы: белый в тёмной теме — вспышка.
        self.assertIn('isSystemInDarkTheme()', screen)


if __name__ == '__main__':
    unittest.main()
