"""Guard: the web client can hide its own bottom bar inside the Android shell.

The hybrid Android app draws a native bottom navigation bar and shows the web
client inside a WebView. On a narrow screen the web client draws its *own*
bottom bar too (`md:hidden`, h-14 in `AppShell.tsx`), so the phone gets two
navigation bars stacked and 56 px of dead padding — a defect visible on the
first launch, not in a test.

The fix is a class the shell puts on `<html>` (`shell-native-nav`) plus a
Tailwind variant. Both halves must exist and agree:

* if the variant is missing from `tailwind.config.js`, the class does nothing
  and the bars stay doubled — silently, because unknown variants are simply
  not generated;
* if the class name differs between the injected script and the config, same
  result;
* if the web bar gains new copies (another `fixed ... bottom-0` nav), they need
  the variant too.

In a browser the class never appears, so the site must not change: this test
also asserts that every `shell-native-nav:` usage is an override, not the only
definition of the element.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
FRONTEND = ROOT / 'frontend'
APP_SHELL = FRONTEND / 'src' / 'app' / 'AppShell.tsx'
TAILWIND = FRONTEND / 'tailwind.config.js'
SHELL_KT = ROOT / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'shell'

CLASS_NAME = 'shell-native-nav'


class HybridShellVariantTest(unittest.TestCase):
    def test_script_marks_the_document(self):
        script = (SHELL_KT / 'WebShellBridge.kt').read_text(encoding='utf-8')
        self.assertIn(
            f"classList.add('{CLASS_NAME}')", script,
            'оболочка не помечает документ: веб-панель останется под нативной',
        )

    def test_tailwind_knows_the_variant(self):
        config = TAILWIND.read_text(encoding='utf-8')
        self.assertIn('addVariant', config, 'вариант Tailwind не объявлен')
        self.assertIn(
            f"'.{CLASS_NAME} &'", config,
            'вариант объявлен для другого класса, чем ставит оболочка',
        )

    def test_bottom_bar_and_its_padding_are_overridden(self):
        shell = APP_SHELL.read_text(encoding='utf-8')
        # Панель: `fixed ... bottom-0 ... md:hidden` + вариант, скрывающий её.
        bar = re.search(r'<nav(?:(?!</nav>).)*?bottom-0(?:(?!</nav>).)*?</nav>', shell, re.S)
        self.assertIsNotNone(bar, 'нижняя панель веба не найдена — тест ничего не проверяет')
        self.assertIn(f'{CLASS_NAME}:hidden', bar.group(0), 'веб-панель не скрывается в приложении')
        # Отступ под панель: без него остаётся 56 px пустоты.
        self.assertIn(
            f'{CLASS_NAME}:pb-0', shell,
            'отступ под скрытой панелью не убран — контент не доходит до низа',
        )

    def test_site_is_unchanged_in_a_browser(self):
        shell = APP_SHELL.read_text(encoding='utf-8')
        bar = re.search(r'<nav(?:(?!</nav>).)*?bottom-0(?:(?!</nav>).)*?</nav>', shell, re.S)
        # Панель должна оставаться видимой в браузере: `md:hidden` — её
        # обычное состояние на телефоне, вариант лишь добавляет скрытие.
        self.assertIn('md:hidden', bar.group(0))
        self.assertNotIn(
            f'className="{CLASS_NAME}:hidden', shell,
            'вариант не должен быть единственным классом элемента',
        )


class ShellAppearanceWiringTest(unittest.TestCase):
    """Масштаб текста из настроек Android должен доходить до WebView.

    Без `textZoom` приложение игнорирует выбор человека в системных
    настройках: он увеличил шрифт потому, что мелкий не читает, — и получил
    мелкий текст в почте. Свой ползунок в приложении этого не заменяет.
    """

    def test_webview_uses_the_system_font_scale(self):
        screen = (SHELL_KT / 'WebShellScreen.kt').read_text(encoding='utf-8')
        self.assertIn('textZoom =', screen, 'WebView не учитывает системный масштаб текста')
        self.assertIn('fontScale', screen, 'масштаб должен браться из конфигурации, а не быть константой')
        self.assertIn('ShellAppearance.textZoomFor', screen)


if __name__ == '__main__':
    unittest.main()
