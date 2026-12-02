"""Guard: мобильное приложение собирается в CI.

Kotlin в этом проекте не компилировался нигде: основной `ci.yml` проверяет
Java, frontend и Python. Проверка чтением ловит опечатки в тексте, но не
неразрешённый импорт и не неверный тип. Итог — правки оболочки жили «на
честном слове» до ручной сборки на ноутбуке.

Здесь проверяется не «файл существует», а то, без чего сборка не даёт
результата: APK собирается, юнит-тесты запускаются, артефакт отдаётся
наружу. Сборка без выгрузки APK не помогает проверить что-либо на телефоне.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / '.github' / 'workflows' / 'android.yml'
GRADLE = ROOT / 'android' / 'app' / 'build.gradle.kts'


class AndroidCiTest(unittest.TestCase):
    def setUp(self):
        self.text = WORKFLOW.read_text(encoding='utf-8')

    def test_android_is_built_on_every_change(self):
        self.assertIn("'android/**'", self.text, 'правка Android не запускает сборку')
        self.assertIn('assembleDebug', self.text)

    def test_tests_run_and_apk_is_published(self):
        self.assertIn('testDebugUnitTest', self.text)
        self.assertIn('upload-artifact', self.text)
        self.assertIn('app-debug.apk', self.text)
        # Без `error` сборка «зелёная» даже когда APK не появился.
        self.assertIn('if-no-files-found: error', self.text)

    def test_sdk_and_jdk_are_installed(self):
        # Без JDK 17 и Android SDK `./gradlew` падает на первом же шаге, и это
        # выглядит как ошибка кода.
        self.assertIn('setup-java', self.text)
        self.assertIn("java-version: '17'", self.text)
        self.assertIn('setup-android', self.text)

    def test_signing_is_not_required_for_debug_build(self):
        # Debug-сборка подписывается отладочным ключом: в CI нет хранилища
        # ключей, и требование подписи сделало бы workflow неработоспособным.
        gradle = GRADLE.read_text(encoding='utf-8')
        self.assertNotIn('signingConfigs', gradle)


if __name__ == '__main__':
    unittest.main()
