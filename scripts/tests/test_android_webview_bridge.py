"""Guard: the WebView bridges in the Android shell stay callable.

Three things in the hybrid shell break silently — no exception, no crash, just a
button that does nothing:

1. `@JavascriptInterface` methods lost to R8. `release` has `isMinifyEnabled`,
   and without a `-keepclassmembers` rule the names `begin`, `chunk`, `finish`,
   `logout` are renamed. Debug builds work, the APK installed on a phone does
   not. That is the worst possible split.
2. A JS interface registered under a name the injected script does not use
   (`addJavascriptInterface(bridge, "CorvexDownload")` vs `window.CorvexShell`).
   The script then sees `undefined` and skips the work.
3. A `blob:`/`a[download]` download path without a click hook, or a file input
   without `onShowFileChooser` — the two native gaps the shell exists to cover.

There is no Android job in CI, so nothing else checks any of this. Like the
other `test_android_*` guards this is not a compiler: it checks properties, not
types.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / 'android'
SHELL = ANDROID / 'app' / 'src' / 'main' / 'java' / 'com' / 'corvex' / 'mobile' / 'ui' / 'shell'
PROGUARD = ANDROID / 'app' / 'proguard-rules.pro'


def _shell_sources() -> dict[Path, str]:
    return {p: p.read_text(encoding='utf-8') for p in sorted(SHELL.glob('*.kt'))}


class WebViewBridgeGuardTest(unittest.TestCase):
    def test_javascript_interfaces_are_kept_from_r8(self):
        sources = _shell_sources()
        rules = PROGUARD.read_text(encoding='utf-8')
        bridged = []
        for path, text in sources.items():
            # Тело класса берём до следующего объявления верхнего уровня: у
            # моста внутри есть вложенный `data class`, и наивный поиск до
            # `\n}` обрезал бы класс на нём.
            for match in re.finditer(
                r'class\s+(\w+)[^{]*\{(.*?)(?=\nclass |\nobject |\Z)', text, re.S
            ):
                if '@JavascriptInterface' in match.group(2):
                    bridged.append((match.group(1), path.name))
        self.assertTrue(bridged, 'в оболочке не нашлось ни одного моста')
        for name, file_name in bridged:
            expected = f'class com.corvex.mobile.ui.shell.{name}'
            self.assertIn(expected, rules, f'{name} ({file_name}) без -keep: R8 переименует методы моста')
            self.assertIn(
                '@android.webkit.JavascriptInterface',
                rules,
                'правило должно сохранять именно методы с @JavascriptInterface',
            )

    def test_registered_interface_names_match_the_scripts(self):
        """Имя регистрации и имя, которое ищет скрипт, — одно и то же.

        Скрипт подставляет имя интерполяцией (`window.$JS_INTERFACE_NAME`),
        поэтому сравнить литералы напрямую нельзя. Проверяем связь: файл,
        объявивший имя, обязан обращаться к мосту в JS, а регистрация в
        WebView обязана брать имя из константы, а не из литерала.
        """
        sources = _shell_sources()
        declared = {}
        for path, text in sources.items():
            for name in re.findall(
                r'JS_INTERFACE_NAME\s*(?::\s*String)?\s*=\s*"(\w+)"', text
            ):
                declared[name] = (path, text)
        self.assertTrue(declared, 'имена мостов не найдены — тест ничего не проверяет')

        for name, (path, text) in declared.items():
            uses = (
                f'window.{name}' in text
                or 'window.$JS_INTERFACE_NAME' in text
                or 'api.$JS_INTERFACE_NAME' in text
            )
            self.assertTrue(uses, f'{path.name}: скрипт не обращается к мосту {name} через window')

        screen = sources.get(SHELL / 'WebShellScreen.kt', '')
        literal_registrations = re.findall(
            r'addJavascriptInterface\(\s*[^,]+,\s*"', screen
        )
        self.assertEqual(
            [], literal_registrations,
            'мост зарегистрирован по литеральному имени: оно разойдётся с константой скрипта',
        )
        self.assertGreaterEqual(
            screen.count('addJavascriptInterface('), len(declared),
            'мостов объявлено больше, чем зарегистрировано в WebView',
        )

    def test_native_gaps_the_shell_exists_for_are_covered(self):
        joined = '\n'.join(_shell_sources().values())
        # input[type=file] в вебе: без этого «скрепка» не открывает выбор.
        self.assertIn('onShowFileChooser', joined)
        # a[download] с blob: в вебе: без перехвата клик ничего не делает.
        self.assertIn('a[download]', joined)
        self.assertIn('createObjectURL', joined, 'хук должен объяснять, что именно перехватывает')
        # Нативные пути сохранения: MediaStore для 29+, публичная папка для 26–28.
        self.assertIn('MediaStore', joined)
        self.assertIn('DownloadManager', joined)

    def test_printing_goes_through_the_native_print_manager(self):
        """Печать в WebView нельзя оставить «не поддерживается».

        `window.print()` в WebView не реализован. Если хук просто сообщает об
        этом, кнопка «Печать» не работает — а отказ в тосте человек читает как
        поломку. Печать обязана идти через PrintManager и отдельный WebView:
        печать основного WebView отправила бы на бумагу весь интерфейс.
        """
        joined = '\n'.join(_shell_sources().values())
        self.assertIn('PrintManager', joined)
        self.assertIn('createPrintDocumentAdapter', joined)
        self.assertIn('printDocument', joined, 'веб не может передать документ нативной печати')
        # Печатаем отдельным WebView, а не тем, в котором открыт веб-клиент.
        self.assertIn('blockNetworkLoads', joined, 'печать не должна ходить в сеть')


if __name__ == '__main__':
    unittest.main()
