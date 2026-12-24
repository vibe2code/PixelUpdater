# Pixel Updater

[Русский](README.md) · [Українська](README.uk.md) · **English**

Pixel Updater installs Android OTA updates on rooted Google Pixel phones. Updates come from Google's servers, from a URL you provide or from a local file.

The app is installed as a Magisk, KernelSU or APatch module and runs as a system app.

## Features

- Install from Google's servers, from a custom OTA URL or from a local ZIP file
- Pause, resume and cancel updates
- Keep Magisk: it is installed to the inactive slot after the update
- Background update checks and notifications
- KMI kernel guard, plus kernel tracking and in-app custom-kernel updates (see below)
- Skip optional post-install scripts to finish faster
- Disable verity and verification, or verity only (off by default)
- The app updates itself: new versions are installed in the background and start working after a reboot. This can be turned off in the settings
- Material 3 Expressive interface in English, Russian and Ukrainian

## Kernel guard (KMI)

If you run a custom kernel (for example with KernelSU), a stock OTA whose kernel has an incompatible KMI can stop the phone from booting. Pixel Updater prevents that:

- **Install-time guard.** After the OTA is written to the inactive slot but before the slot is switched, the app compares the new kernel's KMI with your current one. On a confident mismatch the update is rolled back (`resetStatus`), recorded as deferred, and you get a notification — the phone won't boot into the incompatible slot.
- **Early warning.** Even before the OTA is downloaded, the app compares the Android release from the fingerprint with your kernel's KMI and warns about a likely mismatch.
- **Kernel auto-flash** (off by default). After an incompatible OTA the app can flash a matching custom kernel into the inactive slot.
- **In-app kernel update.** A standalone "Update kernel" action downloads and flashes a new kernel release into the active slot (the current boot image is backed up first), without an OTA.
- **Kernel release tracking.** A background check for new kernel releases on GitHub; the repository is configurable in the settings, and a notification is shown when a new version appears.
- **Correct kernel detection under SUSFS.** The kernel version is read from `/proc/version` and directly from the boot partition (via root), not from `uname`, which SUSFS spoofs to the stock kernel — so the guard keeps working even when the custom kernel is hidden.

All kernel-guard features are configurable and safe by default (nothing is flashed without an action from you).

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
