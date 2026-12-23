# Pixel Updater

[Русский](README.md) · [Українська](README.uk.md) · **English**

Pixel Updater installs Android OTA updates on rooted Google Pixel phones. Updates come from Google's servers, from a URL you provide or from a local file.

The app is installed as a Magisk, KernelSU or APatch module and runs as a system app.

## Features

- Install from Google's servers, from a custom OTA URL or from a local ZIP file
- Pause, resume and cancel updates
- Keep Magisk: it is installed to the inactive slot after the update
- Background update checks and notifications
- Skip optional post-install scripts to finish faster
- Disable verity and verification, or verity only (off by default)
- The app updates itself: new versions are installed in the background and start working after a reboot. This can be turned off in the settings
- Material 3 Expressive interface in English, Russian and Ukrainian

## Requirements

- A Google Pixel with A/B updates
- Android 13 or newer
- Magisk, KernelSU or APatch. Only the Magisk setup can keep root automatically after an update

## Installation

1. Download the `PixelUpdater-…-release.zip` module from the [latest release](https://github.com/vibe2code/PixelUpdater/releases/latest).
2. Install it in Magisk, KernelSU or APatch.
3. Reboot the phone and open Pixel Updater.

## Limitations

- Incremental OTAs are not supported.
- An update cannot be downloaded in advance and installed later: it is written while it downloads.
- The vbmeta options affect verified boot. Wrong values can lead to a data wipe or to a phone that does not boot.

## Origin and license

The project is licensed under [GPL-3.0](LICENSE). It is based on the work of other authors:

[chenxiaolong/Custota](https://github.com/chenxiaolong/Custota) → [PixelUpdater/PixelUpdater](https://github.com/PixelUpdater/PixelUpdater) → [huoren-release/PixelUpdater](https://github.com/huoren-release/PixelUpdater) → this repository

All changes are listed in [CHANGES.md](CHANGES.md) (in Russian).
