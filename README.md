# Hox

Offline voice typing for Android, by The OddBit Lab. Hold a key, talk, text appears. Nothing leaves your phone.

- Site: [oddbitlab.com](https://oddbitlab.com)
- Speech model: [Mox](https://huggingface.co/OddBitLab/mox) (English + French, 253 MB)

## Install

1. Get the `.apk` from [Releases](https://github.com/OddBitLab/hox/releases/latest). Android 12+, ARM64.
2. Open it, allow the install, follow the setup.

## Privacy

- Speech is turned into text on your phone.
- No account, ads or tracking.
- One update check a day, no ID sent. Can be turned off.

## Build

```sh
cd android
./gradlew assembleDebug
```

Needs JDK 21, Android SDK 36, NDK 27.2.12479018.

## Credits

- Based on [Hex](https://github.com/anomalyco/hex) by Christopher Langton (MIT)
- Mox is built on Cohere Transcribe 2.0 Nano by Cohere Labs (Apache 2.0)

## Licence

MIT. See [LICENSE](LICENSE).

Provided as is, with no warranty. Use at your own risk.

Contact: [hello@oddbitlab.com](mailto:hello@oddbitlab.com)
