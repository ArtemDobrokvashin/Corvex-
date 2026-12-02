"""Guard: the shell survives a dead WebView renderer and can retry.

Android kills the WebView renderer process when memory runs low. After that the
WebView instance is unusable for good, and `reload()` on it does nothing — the
screen stays white until the app is restarted. So the shell must

1. handle `onRenderProcessGone` (returning `true` means "I handled it");
2. build a *new* WebView afterwards, not reload the dead one;
3. give the user a way back without knowing the trick: an error screen with a
   retry button.

Two distinct failures, two distinct recoveries — a network error must not throw
away the WebView (the session cookie and history survive in it), and a renderer
crash must. This test checks that the two paths stay separate; the exact
Compose mechanics are not checked, because nothing here can compile Kotlin.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SHELL = ROOT / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'shell'
SCREEN = SHELL / 'WebShellScreen.kt'
STRINGS = ROOT / 'android' / 'app' / 'src' / 'main' / 'res' / 'values' / 'strings.xml'


class WebViewRecoveryTest(unittest.TestCase):
    def setUp(self):
        self.source = SCREEN.read_text(encoding='utf-8')

    def test_renderer_death_is_handled(self):
        # Берём именно переопределение, а не упоминание в комментарии.
        match = re.search(r'override fun onRenderProcessGone\b.*?\n                \}', self.source, re.S)
        self.assertIsNotNone(match, 'onRenderProcessGone не переопределён')
        self.assertIn(
            'return true', match.group(0),
            'вернуть false — значит оставить белый экран',
        )

    def test_dead_webview_is_recreated(self):
        # Ключ remember обязан зависеть от поколения, иначе новый WebView не
        # создастся и «Повторить» будет нажиматься в пустоту.
        self.assertRegex(self.source, r'remember\s*\(\s*webViewGeneration\s*\)')
        self.assertIn('webViewGeneration++', self.source)

    def test_network_error_does_not_recreate_the_webview(self):
        # Обратная сторона: сеть пропала — рендерер жив. Пересоздавать WebView
        # значит потерять историю и введённый текст без причины.
        self.assertIn('rendererCrashed', self.source)
        error_block = self.source[self.source.index('onReceivedError'):]
        error_block = error_block[:error_block.index('\n                }')]
        self.assertIn('rendererCrashed = false', error_block)

    def test_error_screen_offers_retry(self):
        self.assertIn('fun retry()', self.source)
        strings = STRINGS.read_text(encoding='utf-8')
        self.assertIn('name="shell_retry"', strings)
        self.assertIn('R.string.shell_retry', self.source)


if __name__ == '__main__':
    unittest.main()
