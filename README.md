# Lumina Android Lab

Integration tests for the signed Lumina AArch64 package repository in a full Android ARM64 guest, with APK compilation on a GitHub-hosted x86-64 Linux runner and guest execution on a native ARM64 runner. The guest uses a SHA-256-pinned community build of Android Emulator 35.6.3 with TCG, an emulated GICv3, and a single Cortex-A57 virtual CPU.

## Validation

The workflow installs the Android SDK and a stock Android 14 AOSP ARM64 system image, boots a fresh AVD using software CPU emulation, and installs an instrumentation APK (min/target SDK 28). The APK verifies the downloaded bootstrap against the SHA-256 of the signature-verified release artifact, extracts it into application-private storage, synchronizes Pacman and runs Python, Clang C/C++, OpenJDK 25, CMake and Git tests. Node.js, PHP and Go are tested when available in the synchronized repository.

Set the repository variable `LUMINA_SIGNING_FINGERPRINT` to the independently verified Lumina signing fingerprint for pinned trust. Without it, the initial public key is obtained from the Lumina release HTTPS endpoint.

The workflow preserves SELinux enforcement and verifies the guest API level, ABI and kernel architecture. Kernel crashes and unexpected reboots terminate validation immediately. Each command records its exit status, output and duration. Diagnostic logs are uploaded on failure as well as success.

## Caching

SDK command-line tools are keyed by their archive digest. Build SDK packages and the ARM64 system image are keyed by their resolved repository revisions; the native emulator is keyed by its archive digest. Gradle dependencies and the test APK are cached separately, with the APK keyed by source and toolchain inputs. Mutable package indexes, bootstrap contents and guest application state are fetched or created anew for each run.
