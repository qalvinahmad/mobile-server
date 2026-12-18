# Building

## Requirements

- JDK 21
- Android SDK with platform 36 and build-tools 36
- Gradle 8.14.3 (the wrapper is included)
- An arm64 Android device or emulator for testing

`local.properties` must point at the SDK:

```properties
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
```

## Debug build

PowerShell:

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-21"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Bash:

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The APK is about 35 to 45 MB because it bundles proot, its loader, and cloudflared.

To try Telegram alerts without a bot, point a debug build at a fake Bot API:
`./gradlew assembleDebug -PtelegramApi=http://10.0.2.2:8137`. Release builds ignore it.

## Tests

```bash
./gradlew testDebugUnitTest lintDebug
```

## Release build

Create `keystore.properties` in the project root (gitignored):

```properties
storeFile=keystore/mobile-server.jks
storePassword=...
keyAlias=mobile-server
keyPassword=...
```

Then:

```bash
./gradlew assembleRelease
```

`app/build.gradle.kts` reads `keystore.properties` from the project root. If any of the
four values are missing, the release build is unsigned. CI uses the same values passed as
`MOBILESERVER_*` environment variables, so the local and CI APKs use the same certificate.
See `.github/workflows/release.yml`.

## Native binaries

The following files must exist:

```
app/src/main/jniLibs/arm64-v8a/libproot.so
app/src/main/jniLibs/arm64-v8a/libproot-loader.so
app/src/main/jniLibs/arm64-v8a/libcloudflared.so
```

They come from [Homedroid](https://github.com/sudiptacmd/homedroid) and
[cloudflared](https://github.com/cloudflare/cloudflared). They are real executables named
`lib*.so` so Android extracts them to `nativeLibraryDir`.

## CI

`.github/workflows/ci.yml` runs the unit tests and lint and builds a debug APK on every push and
pull request, and uploads the APK as an artifact.

`.github/workflows/release.yml` runs on tags matching `v*`:

- with the signing secrets set, it builds a signed APK and attaches it to a GitHub release;
- without them it stops after a notice, because a debug APK from CI could not update an
  installed app. Build the APK locally and upload it with `gh release create`.

### Signing secrets

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | Base64 of the keystore file |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias |
| `KEY_PASSWORD` | Key password |

Generate a keystore (PKCS#12 uses the same password for the store and the key):

```bash
keytool -genkeypair -v \
  -keystore keystore/mobile-server.jks \
  -alias mobile-server \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storetype PKCS12 -storepass "$STORE_PASSWORD" -keypass "$STORE_PASSWORD" \
  -dname "CN=Mobile Server, OU=Mobile, O=Mobile Server, L=Jakarta, C=ID"
```

Base64 encode it:

```bash
base64 < keystore/mobile-server.jks | tr -d '\n' > keystore.b64
gh secret set KEYSTORE_BASE64 < keystore.b64
gh secret set KEYSTORE_PASSWORD
gh secret set KEY_ALIAS
gh secret set KEY_PASSWORD
```

Keep the keystore and passwords somewhere safe. Losing them means future releases cannot
update an installed app.

Verify a signed APK:

```bash
# Linux or macOS
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs \
  app/build/outputs/apk/release/app-release.apk

# Windows
& "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --print-certs `
  app\build\outputs\apk\release\app-release.apk
```

Changing the signing key forces every installed user to uninstall the old app first.

## Project layout

```
app/src/main/java/com/qalvinahmad/mobileserver/
├── core/
│   ├── Paths.kt              storage layout
│   ├── Proot.kt              proot command builder
│   ├── Rootfs.kt             download and unpack Debian
│   ├── Tar.kt                safe tar extractor
│   ├── Proc.kt               process-tree helpers
│   ├── TerminalSession.kt    PTY shell
│   ├── Metrics.kt            CPU/RAM/disk/network sampler
│   ├── Settings.kt           non-secret preferences
│   ├── Alerts.kt             alert text and outage tracking
│   ├── AlertMonitor.kt       decides what to report
│   ├── Telegram.kt           Bot API client and queue
│   ├── WorkerMonitor.kt      status of Supervisor programs
│   ├── RuntimeManager.kt     install/discover runtimes
│   ├── BackendManager.kt     keys and Studio of the backend
│   ├── Registry.kt           Docker registry client
│   ├── ContainerManager.kt   containers through proot
│   ├── SecureChannel.kt      encrypted link between phones
│   ├── ClusterManager.kt     pairing, copies, load balancer
│   └── ServerController.kt   state, services, supervision
├── service/ServerService.kt  foreground service
└── ui/                       Compose screens and components
```
