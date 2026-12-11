# Lumina Android Lab

Integration tests for the signed Lumina x86_64 package repository in a full Android guest on a GitHub-hosted x86_64 Linux runner with KVM acceleration.

## Validation

The workflow installs the official Android Emulator, build SDK (API 35) and a stock Android 14 AOSP x86_64 system image. It requires working KVM, boots a fresh AVD and installs an instrumentation APK (min/target SDK 28). The APK selects the architecture-specific bootstrap using the guest architecture and checks its SHA-256 against the signature-verified release archive before extraction into application-private storage. Pacman synchronizes the native repository and installs Python, Clang C/C++, OpenJDK 25, CMake and Git for execution tests. Node.js, PHP and Go are tested when available in the synchronized repository.

Set the repository variable `LUMINA_SIGNING_FINGERPRINT` to the independently verified Lumina signing fingerprint for pinned trust. Without it, the initial public key is obtained from the Lumina release HTTPS endpoint.

The workflow verifies the guest API level, ABI, kernel architecture and SELinux enforcement. Kernel crashes and unexpected reboots terminate validation. Each command records its exit status, output and duration. Diagnostic logs are uploaded on failure as well as success.

## Caching

SDK command-line tools are keyed by their archive digest. Build and runtime SDK packages are keyed separately by resolved repository revisions. Gradle dependencies and the test APK are cached independently, with the APK keyed by source and build toolchain inputs. Mutable Lumina indexes, bootstrap contents and guest application state are fetched or created anew for each run.
