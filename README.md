# Pixel Updater

**Русский** · [Українська](README.uk.md) · [English](README.en.md)

Pixel Updater устанавливает OTA-обновления Android на телефоны Google Pixel с root-доступом. Обновления берутся с серверов Google, по указанному вами адресу или из локального файла.

Приложение ставится как модуль Magisk, KernelSU или APatch и работает как системное.

## Возможности

- Установка с серверов Google, по своему адресу OTA или из локального ZIP-файла
- Пауза, продолжение и отмена обновления
- Сохранение Magisk: после обновления он устанавливается в неактивный слот
- Фоновая проверка обновлений и уведомления
- Пропуск необязательных скриптов, чтобы установка шла быстрее
- Отключение Verity и Verification или только Verity (по умолчанию выключено)
- Интерфейс Material 3 Expressive на русском, украинском и английском языках

## Требования

- Google Pixel с поддержкой A/B-обновлений
- Android 13 или новее
- Magisk, KernelSU или APatch. Автоматически сохранять root после обновления умеет только вариант с Magisk

## Установка

1. Откройте [Actions → PR Build](https://github.com/vibe2code/PixelUpdater/actions/workflows/pr.yml), выберите последнюю успешную сборку и скачайте артефакт `PixelUpdater-…`. Для этого нужно войти в GitHub.
2. Распакуйте скачанный архив и установите модуль `PixelUpdater-…-release.zip` из него в Magisk, KernelSU или APatch.
3. Перезагрузите телефон и откройте Pixel Updater.

## Ограничения

- Инкрементальные OTA не поддерживаются.
- Нельзя заранее скачать обновление и установить его позже: загрузка и запись идут одновременно.
- Настройки Vbmeta влияют на проверенную загрузку. Неверные значения могут привести к стиранию данных или к тому, что телефон не загрузится.

## Происхождение и лицензия

Проект распространяется по лицензии [GPL-3.0](LICENSE). Он основан на работе других авторов:

[chenxiaolong/Custota](https://github.com/chenxiaolong/Custota) → [PixelUpdater/PixelUpdater](https://github.com/PixelUpdater/PixelUpdater) → [huoren-release/PixelUpdater](https://github.com/huoren-release/PixelUpdater) → этот репозиторий

Все изменения перечислены в [CHANGES.md](CHANGES.md).
