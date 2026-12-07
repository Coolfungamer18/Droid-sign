# DroidSign

Android app for importing, inspecting and exporting IPA files, with an optional certificate server.

**Status: alpha (v0.4.2).**

Working: IPA import with real Info.plist parsing, Mach-O check via NDK, saving a staged copy,
USB host detection, mDNS discovery, Keystore vault, in-app guide.

Beta / untested against real Apple accounts: Apple ID sign-in (SRP login plus the trusted-device code),
and downloading certificates from a DroidSign certificate server (`backend/`).

Not implemented yet: certificate/profile issuance from Apple, real code signing, and the
usbmuxd/lockdownd/AFC/installation_proxy client. The "staged" IPA is an unsigned copy.

## Parts
- `app/` - the Android app
- `backend/` - the admin certificate server (see `backend/README.md`)
- `tools/gsa-crosscheck/` - checks the sign-in math against an independent implementation

## Build
CI builds `app-debug.apk` on every push and also runs the backend tests and the sign-in cross-check.
Local: `gradle wrapper` once, then `./gradlew assembleDebug`.
