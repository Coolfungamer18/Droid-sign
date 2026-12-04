# DroidSign

Android app for importing, inspecting and exporting IPA files.

**Status: alpha (v0.3.0).** Working: IPA import with real Info.plist parsing, Mach-O header
check via NDK, saving a staged copy to device storage, USB host detection, mDNS discovery,
Keystore vault, Room storage, in-app guide and troubleshooting.

**Not implemented yet:** Apple ID sign-in (GrandSlam SRP + trusted-device code),
certificate/profile issuance, real code signing, and the usbmuxd/lockdownd/AFC/
installation_proxy client. The "staged" IPA is an unsigned copy.

## Build
- CI: push to GitHub; the "Build APK" workflow uploads `app-debug.apk` as an artifact.
- Local: `gradle wrapper` once, then `./gradlew assembleDebug`.
