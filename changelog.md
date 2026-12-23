### 2026-12-23 v1.0.0-release

Первый релиз этой версии Pixel Updater для Google Pixel с root-доступом.

**Исправлено**
- Приложение запускается на сборке `CP4A.261205.008.B2` (Pixel 11). Раньше Android завершал его сразу при запуске, потому что модуль не понимал новую политику SELinux.
- Приложение больше не падает, если другой root-модуль подменяет шрифт эмодзи.
- Кнопки экспорта и очистки логов работают всегда.

**Новое**
- Автообновление приложения: новые версии ставятся в фоне и включаются после перезагрузки. Отключить его можно в настройках, в разделе «О приложении».
- Дизайн Material 3 Expressive.
- Полный перевод на русский и украинский, третий язык — английский. По умолчанию используется язык системы.

**Установка**
1. Скачайте `PixelUpdater-v1.0.0-release.zip`.
2. Установите его в Magisk, KernelSU или APatch.
3. Перезагрузите телефон.

Проект основан на [huoren-release/PixelUpdater](https://github.com/huoren-release/PixelUpdater), [PixelUpdater/PixelUpdater](https://github.com/PixelUpdater/PixelUpdater) и [chenxiaolong/Custota](https://github.com/chenxiaolong/Custota). Лицензия GPL-3.0.

