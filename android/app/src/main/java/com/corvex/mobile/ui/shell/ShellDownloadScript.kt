package com.corvex.mobile.ui.shell

/**
 * Скрипт, который перехватывает скачивания в веб-клиенте.
 *
 * <p>Проблема. `MailPage` скачивает вложение так:</p>
 * <pre>
 *   const blob = await mailApi.downloadAttachment(id, partIndex);
 *   const url = URL.createObjectURL(blob);
 *   const link = document.createElement('a');
 *   link.href = url; link.download = fileName; link.click();
 * </pre>
 * <p>В браузере клик по такой ссылке отдаёт файл менеджеру загрузок. В
 * WebView это ничего не делает: загрузчик есть, но он не запускается с
 * `blob:`-ссылки, а человек не видит ни файла, ни ошибки.</p>
 *
 * <p>Что делаем. Перехватываем нажатие на `<a download>` до того, как оно
 * дойдёт до WebView, и отдаём байты нативной части через мост
 * {@code CorvexDownload}. Нативная часть пишет файл в «Загрузки»
 * (см. {@link ShellDownloads}).</p>
 *
 * <p>Почему перехват на `click`, а не `WebView.setDownloadListener`.
 * `DownloadListener` не вызывается для `blob:` и `data:` вовсе, а для
 * `http(s)` вызывается уже после того, как клик обработан. Событие `click` —
 * единственная точка, где ещё можно перехватить, и единственная, которая
 * работает одинаково для всех трёх схем.</p>
 *
 * <p>Три схемы, три разных пути к байтам:</p>
 * <ul>
 *   <li>{@code blob:} — ссылка живёт только внутри страницы. `fetch` её
 *       читает (cookie и авторизация страницы используются сами собой),
 *       наружу уходят уже байты.</li>
 *   <li>{@code http(s):} — обычный адрес файла. Отдаём нативному
 *       `DownloadManager` вместе с cookie WebView: он качает в фоне и
 *       показывает уведомление. Ограничение: адрес, которому нужен именно
 *       заголовок `Authorization` (Bearer), так не скачается — но все
 *       вложения в веб-клиенте приходят через `blob:` (см. ниже), а он
 *       этим путём и не идёт.</li>
 *   <li>{@code data:} — байты уже в адресе, декодируем на месте.</li>
 * </ul>
 */
object ShellDownloadScript {

    /** Отдельное имя: у моста загрузки другая зона ответственности. */
    const val JS_INTERFACE_NAME = "CorvexDownload"

    /** Сколько кусков по 512 КиБ: 52 × 512 КиБ ≈ 26 МиБ, предел в ShellDownloads. */
    const val CHUNK_SIZE: Int = 512 * 1024

    /**
     * Тело скрипта. Идемпотентно (флаг `__corvexDownloadHooked`): WebView
     * внедряет его и после навигации, и после истории SPA.
     *
     * <p>Имя файла берём из `download`, а если его нет — из последнего
     * сегмента пути. Всё, что касается файловой системы, решает Android.</p>
     */
    val HOOK: String = """
        (function () {
          if (window.__corvexDownloadHooked) { return; }
          window.__corvexDownloadHooked = true;

          var bridge = function () { return window.$JS_INTERFACE_NAME; };

          function fileNameFor(link, url) {
            var name = link.getAttribute('download');
            if (name && name.length) { return name; }
            if (url.indexOf('data:') === 0) { return 'file'; }
            try {
              var path = new URL(url, location.href).pathname;
              var last = decodeURIComponent(path.substring(path.lastIndexOf('/') + 1));
              return last || 'file';
            } catch (e) { return 'file'; }
          }

          function b64(bytes) {
            var binary = '';
            for (var i = 0; i < bytes.length; i++) { binary += String.fromCharCode(bytes[i]); }
            return btoa(binary);
          }

          // Байты уходят нативной части кусками: один base64 на 26 МиБ — это
          // две лишние копии строки в памяти телефона.
          function sendBytes(name, mime, bytes) {
            var api = bridge();
            if (!api) { return false; }
            api.begin(name, mime);
            for (var offset = 0; offset < bytes.length; offset += $CHUNK_SIZE) {
              var slice = bytes.subarray(offset, Math.min(offset + $CHUNK_SIZE, bytes.length));
              api.chunk(b64(slice));
            }
            api.finish();
            return true;
          }

          function fail(reason) {
            var api = bridge();
            if (api && api.failed) { api.failed(String(reason || 'загрузка не удалась')); }
          }

          function fromDataUrl(link, url) {
            try {
              var comma = url.indexOf(',');
              var meta = url.substring(5, comma);
              var isBase64 = meta.indexOf('base64') >= 0;
              var mime = meta.split(';')[0] || 'application/octet-stream';
              var payload = url.substring(comma + 1);
              var bytes;
              if (isBase64) {
                var raw = atob(payload);
                bytes = new Uint8Array(raw.length);
                for (var i = 0; i < raw.length; i++) { bytes[i] = raw.charCodeAt(i); }
              } else {
                bytes = new TextEncoder().encode(decodeURIComponent(payload));
              }
              if (!sendBytes(fileNameFor(link, url), mime, bytes)) { window.open(url, '_blank'); }
            } catch (e) { fail('встроенный файл повреждён'); }
          }

          // Печать. Веб печатает письмо через print() у невидимого iframe, а
          // если это не сработало — через window.open('', '_blank') и
          // document.write. В WebView print() не реализован вовсе, а окно с
          // документом человеку нечем напечатать. Молчать нельзя: кнопка
          // «Печать» иначе не делает ничего и не говорит почему.
          var open = window.open;
          window.open = function (url) {
            if (!url) {
              var api = bridge();
              if (api && api.unsupported) { api.unsupported('print'); }
              return null;
            }
            return open.apply(window, arguments);
          };

          document.addEventListener('click', function (event) {
            var link = event.target && event.target.closest ? event.target.closest('a[download]') : null;
            if (!link) { return; }
            var url = link.href;
            if (!url) { return; }

            // Отменяем действие по умолчанию раньше, чем WebView начнёт
            // грузить ссылку: иначе браузерный загрузчик создаст второй файл.
            event.preventDefault();
            event.stopPropagation();

            if (url.indexOf('data:') === 0) { fromDataUrl(link, url); return; }

            if (url.indexOf('http:') === 0 || url.indexOf('https:') === 0) {
              // Серверный адрес: у страницы он авторизован заголовком, а не
              // cookie, поэтому качает нативный DownloadManager. Заголовок
              // передаём с самой ссылки, если веб его туда положил.
              var api = bridge();
              if (api && api.downloadUrl) {
                api.downloadUrl(url, fileNameFor(link, url));
              } else {
                window.open(url, '_blank');
              }
              return;
            }

            // blob: и object URL — байты доступны только внутри страницы.
            fetch(url, { credentials: 'include' })
              .then(function (response) {
                if (!response.ok) { throw new Error('HTTP ' + response.status); }
                var mime = response.headers.get('content-type') || 'application/octet-stream';
                return response.arrayBuffer().then(function (buffer) {
                  return { name: fileNameFor(link, url), mime: mime, bytes: new Uint8Array(buffer) };
                });
              })
              .then(function (file) {
                if (!sendBytes(file.name, file.mime, file.bytes)) { window.open(url, '_blank'); }
              })
              .catch(function (error) { fail(error && error.message); });
          }, true);
        })();
    """.trimIndent()
}
