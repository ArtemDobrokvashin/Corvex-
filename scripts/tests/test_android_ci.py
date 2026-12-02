"""Guard: мобильное приложение собирается, а не только читается.

Kotlin в этом проекте не компилировался нигде: основной `ci.yml` проверяет
Java, frontend и Python. Вычитка ловит опечатки в тексте, но не «импорт есть,
а нужного расширения нет» и не неверный тип — итог: правки оболочки жили на
честном слове до ручной сборки на ноутбуке с Android Studio.

Здесь проверяется не «файл существует», а то, без чего сборка не даёт
результата:

* джоба запускает `assembleDebug` и `testDebugUnitTest`;
* APK выкладывается артефактом (`if-no-files-found: error` — иначе зелёная
  сборка без APK ничего не значит);
* wrapper лежит в репозитории: без `gradle-wrapper.jar` первый же шаг падает
  с `gradlew: not found`, и это выглядит как ошибка кода.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
TEMPLATE = ROOT / 'docs' / 'ci' / 'android-job.yml'
WRAPPER = ROOT / 'android' / 'gradle' / 'wrapper' / 'gradle-wrapper.jar'
GRADLEW = ROOT / 'android' / 'gradlew'
GRADLE = ROOT / 'android' / 'app' / 'build.gradle.kts'


class AndroidCiTest(unittest.TestCase):
    def setUp(self):
        self.text = TEMPLATE.read_text(encoding='utf-8')

    def test_build_and_tests_are_in_the_job(self):
        self.assertIn('assembleDebug', self.text)
        self.assertIn('testDebugUnitTest', self.text)

    def test_apk_is_published(self):
        self.assertIn('upload-artifact', self.text)
        self.assertIn('/apk/debug/', self.text)
        # Без `error` сборка «зелёная» даже когда APK не появился.
        self.assertIn('if-no-files-found: error', self.text)

    def test_wrapper_is_committed(self):
        # `gradlew` без jar — это скрипт, который нечего запускать.
        self.assertTrue(GRADLEW.exists(), 'gradlew отсутствует: джоба упадёт сразу')
        self.assertTrue(WRAPPER.exists(), 'gradle-wrapper.jar отсутствует')
        self.assertTrue(GRADLEW.stat().st_mode & 0o111, 'gradlew без права выполнения')

    def test_sdk_and_jdk_are_installed(self):
        self.assertIn('setup-java', self.text)
        self.assertIn('java-version', self.text)
        # Android SDK ставится отдельным шагом: без него нет `aapt2` и платформы.
        self.assertTrue(
            'setup-android' in self.text or 'ANDROID_HOME' in self.text,
            'в джобе нет шага установки Android SDK'
        )

    def test_signing_is_not_required_for_debug_build(self):
        # Debug подписывается отладочным ключом: в CI нет хранилища ключей, и
        # требование подписи сделало бы сборку неработоспособной.
        self.assertNotIn('signingConfigs', GRADLE.read_text(encoding='utf-8'))


if __name__ == '__main__':
    unittest.main()
