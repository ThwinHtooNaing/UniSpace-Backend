# UniSpace B10 Android acceptance

This standalone debug APK uses Android Credential Manager and Android Keystore to exercise the existing UniSpace backend routes. It has its own Gradle build and uses the previously verified B3 pilot identity to allow reuse of the registered Android OAuth client. Use a clean Google Play AVD for the approved run.

## Build and verify the APK

Use JDK 21, Android SDK 36, Gradle 9.3.1 and the existing B3 debug keystore. Supply its path explicitly. The build fails when the keystore is missing. Verify the signer on the output APK before installing it or configuring Google OAuth.

```powershell
gradle -p tools/b10-android-acceptance assembleDebug "-Pb10DebugKeystore=$env:USERPROFILE/.android/debug.keystore"
$apk = 'tools/b10-android-acceptance/build/outputs/apk/debug/b10-android-acceptance-debug.apk'
& "$env:ANDROID_HOME/build-tools/36.0.0/aapt2.exe" dump badging $apk | Select-String '^package:'
& "$env:ANDROID_HOME/build-tools/36.0.0/apksigner.bat" verify --print-certs $apk
```

| Property | Expected value |
|---|---|
| Package | `com.unispace.pilot.unispace_oauth_pilot` |
| SHA-1 | `78:D5:CC:E1:BD:7D:00:AA:E5:2C:3D:8D:D6:9B:EF:89:40:FF:4F:F0` |
| SHA-256 | `98:C2:FF:92:4C:C5:75:DC:9D:AA:56:E9:6F:7E:C7:E2:DB:11:7D:97:DF:86:19:2A:F3:CD:C5:A4:EA:C7:97:B2` |

## Use on isolated HTTPS

The APK connects only to `https://10.0.2.2:18443/api/v1`, which maps to a dedicated loopback API on the emulator host. Start with Google and SMTP disabled for the anonymous smoke check. Copy the isolated API's public X.509 certificate to the emulator and select it in the app. **Verify HTTPS** expects `401 AUTHENTICATION_REQUIRED` from the protected profile route. The imported certificate is app-scoped. Android still validates the hostname. The APK rejects cleartext and does not follow redirects.

On a fresh Google Play AVD, the system picker opened **Downloads**, the APK imported the disposable certificate, and **Verify HTTPS** displayed `Trusted HTTPS · anonymous profile denied (401)`. The app checks the exact error code `AUTHENTICATION_REQUIRED`. Android recorded a 7.29-second cold launch of DocumentsUI and no ANR. An immediate UI query arrived before a root window was available. Wait for the picker to finish opening before selecting the certificate. The earlier System UI ANR did not recur, and its original trace was unavailable.

The separate `assembleDebugAndroidTest` APK runs the same acceptance client's certificate import and HTTPS request in the app process without opening the picker. It passed three checks: the expected anonymous 401, rejection of an unrelated certificate, and rejection of a trusted certificate issued only for `127.0.0.1` when connecting to `10.0.2.2`. `HttpsSmokeInstrumentation` accepts URL-safe Base64 encodings of the public certificates through ADB arguments `certificate` and `unrelatedCertificate`. For an isolated backend serving a certificate with only `IP:127.0.0.1`, pass its public certificate and `mode=wrong-hostname`. The test restores the app's prior certificate selection. Build and run it on a disposable emulator with Google and SMTP disabled. [Android command-line test documentation](https://developer.android.com/studio/test/command-line)

## Google sign-in diagnostics

Google and HTTPS have separate status fields. The APK stores the latest Google milestone or result across Activity recreation. `adb logcat -s B10GoogleAttempt` shows fixed event names for challenge preparation, request dispatch, callback, token parsing, and exchange. It also distinguishes cancellation, provider errors, parsing failures, TLS or transport errors, and an interrupted Activity. The diagnostics record no provider response data or exception messages.

`adb logcat -s B10GoogleExchange` shows which submission started, which expected status and problem code the client verified, and the exception class for any submission that stopped. The client reads the error stream for an HTTP rejection and preserves I/O failures while reading that stream. A valid 401 problem response still has to match the expected error code before another exchange can begin.

Build the test APK with `assembleDebugAndroidTest`, install both APKs on a disposable emulator with airplane mode enabled, and run this offline check. The test mode simulates callbacks and uses a stub exchange without launching Credential Manager.

```powershell
adb -s $serial shell am instrument -w -r -e mode google-diagnostics com.unispace.pilot.unispace_oauth_pilot.test/com.unispace.acceptance.HttpsSmokeInstrumentation
```

For the offline exchange regression, start [GoogleExchangeFixture.java](fixtures/GoogleExchangeFixture.java) with JDK 21 and a disposable PKCS#12 server key containing the IP SAN `10.0.2.2`. Pass the keystore path as its only argument and its password privately through `B10_EXCHANGE_FIXTURE_STORE_PASSWORD`. It listens on host loopback port 18443. On a clean disposable emulator, run the same instrumentation component with `-e mode google-exchange-https` and URL-safe Base64 public certificates in `certificate` and `unrelatedCertificate`. The fixture uses synthetic tokens and does not call Google or a database.

## Live journey

After separate live authorization, enter the approved Web client ID in the APK and enable the matching audience and presenter on the isolated API. The app follows the existing challenge and exchange, registration OTP, P-256 device proof, refresh and sign-out contracts. It asks for confirmation before requesting a Google credential or sending the single registration OTP. It uses only the server's exact nonce and keeps the Google ID token and registration OTP in process memory. The Android Keystore holds the device key and encrypts saved session credentials. The interface displays outcomes and HTTP status only.

After OTP verification, restart the isolated API with the same TLS, database, JWT and HMAC settings and its SMTP host unset. Confirm that SMTP is disabled before continuing to the device challenge. This prevents any unexpected new-device branch from sending a second email. After enrollment, restart the API again and force-stop and relaunch the APK, then use its restore, rotation, trusted-return and sign-out steps. A failed or interrupted one-shot step requires reviewing its server-side outcome before authorizing another run. Clear the emulator's test app data and dispose of temporary backend credentials after evidence is recorded.

The [B10 runbook](../../docs/development/b10-lan-development.md#proposed-first-live-google-and-trusted-device-run) defines the live approval scope, database effects and evidence to record.
