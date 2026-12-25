### 2026-12-25 v1.1.1-release

Pixel Updater v1.1.1

**Исправлено**
- Приложение запускается на ядрах KernelSU с функцией «SELinux Hide» (проверено на Pixel 11). Раньше Android завершал его сразу при запуске, даже если приложению был выдан root. Отключать SELinux Hide не нужно.

**Установка**
1. Скачайте `PixelUpdater-v1.1.1-release.zip`.
2. Установите его в Magisk, KernelSU или APatch.
3. Перезагрузите телефон.

Если v1.1.0 у вас не открывается, автообновление не сработает: установите эту версию вручную.


### 2026-12-24 v1.1.0-release

Pixel Updater v1.1.0

KMI-aware kernel guard for rooted Pixels running a custom kernel.

- Install-time KMI guard: before an OTA's slot is switched, the new kernel's
  KMI is compared with your current custom kernel; a confident mismatch is
  rolled back (resetStatus), recorded as deferred, and you are notified, so
  the phone never boots into an incompatible slot.
- Pre-download early warning when the OTA's Android release likely mismatches
  your kernel's KMI.
- Optional kernel auto-flash into the inactive slot after an incompatible OTA
  (off by default).
- Standalone "Update kernel" action: download and flash a newer custom-kernel
  release into the active slot without an OTA; the current boot image is backed
  up first.
- Kernel release tracking on GitHub (repository configurable) with notifications.
- SUSFS-aware kernel detection: the running kernel is read from /proc/version
  and the boot partition via root, not from uname (which SUSFS spoofs to the
  stock kernel), so the guard works even when the custom kernel is hidden.

READMEs document the kernel guard in Russian, Ukrainian and English.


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

