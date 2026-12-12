# Third-party notices

The ADB client, key management, pairing protocol, JNI pairing code, and logging header derive from [RikkaApps/Shizuku v13.6.0](https://github.com/RikkaApps/Shizuku/tree/2650830c5b099ae0dd34fedf614d4f592ca05d65), licensed under [Apache License 2.0](app/src/main/assets/LICENSE-Shizuku.txt).

The Kotlin and JNI files were adapted for this app's package, its loopback-only wireless transport, and bundled Conscrypt. The modified files carry an upstream attribution header.

The build also includes [Conscrypt](https://github.com/google/conscrypt), [BoringSSL](https://boringssl.googlesource.com/boringssl/), and [Bouncy Castle](https://www.bouncycastle.org/licence.html).

The app update installer uses [AndroidX Core FileProvider](https://developer.android.com/reference/androidx/core/content/FileProvider), licensed under [Apache License 2.0](app/src/main/assets/LICENSE-Shizuku.txt).
