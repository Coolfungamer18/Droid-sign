# DroidSign

Android app scaffold for importing, inspecting and staging IPA files for iPhone sideloading.

**Status: alpha scaffold.** Implemented: USB host detection, mDNS discovery, Keystore vault,
Room persistence, IPA structure inspection, NDK Mach-O header check, 7-day expiry tracking.
Not implemented: Apple SRP/GSA sign-in, certificate/profile issuance, CodeDirectory signing,
usbmuxd/lockdownd pairing, AFC and installation_proxy transfer.

## Build
- Android Studio: open the folder, sync, Build > Build APK(s).
- CLI: `gradle wrapper` once, then `./gradlew assembleDebug`.
- CI: push to GitHub; the "Build APK" workflow uploads `app-debug.apk` as an artifact.
