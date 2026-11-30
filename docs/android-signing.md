# Android signing and key rotation

Release signing uses a new PiperOS certificate with a non-default serial. The private PKCS#12 keystore and its local password file live under `%USERPROFILE%\.android\PiperOS\`; they are intentionally excluded from Git. Back up both securely. Anyone who loses the keystore cannot sign future updates with this certificate.

`app/signing/piperos-signing-lineage.bin` is the public proof-of-rotation from the previous Android debug signing certificate to the new PiperOS release certificate. `piperos-signing-lineage-v31.bin` continues the lineage to the V3.1 signer. Keep both files with the project for every future release.

When local signing properties exist, distribution APKs are post-signed with V1/V2/V3, V3.1 from Android 13, and a V3.2 hybrid block from Android 17 (API 37). The V3.2 block uses a new RSA classical signer and a new ML-DSA-65 PQC signer. Android 16 and earlier skip V3.2 and verify the V3.1-or-earlier fallback. Android 17 verifies both V3.2 signers and the shared history. The two V3.2 lineage files duplicate the existing history through the V3.1 signer and then branch to their respective new key; the platform merges the hybrid pair during verification.

The V3.2 private PKCS#12 keystores and passwords stay under `%USERPROFILE%\.android\PiperOS\`. Back them up securely with all existing signing keystores and the local `signing.properties`; they are not checked into Git. Public certificate files and proof-of-rotation lineages live under `app/signing/`. Add the SHA-1 and SHA-256 fingerprints of both new V3.2 certificates to Firebase Android app settings, alongside the existing release fingerprints. The updater checks V3.2 on Android 17+ and verifies V1/V2/V3/V3.1 fallback schemes on older Android releases.

Run `scripts/provision-v32-signers.ps1` once to generate the new key pair and lineage files. CI without local signing secrets continues to use the Android debug key and is not suitable for distribution. To create a distributable APK:

```powershell
.\gradlew.bat assembleRelease
.\scripts\sign-apk-with-lineage.ps1 -ApkPath .\app\build\outputs\apk\release\app-release.apk
```

The script writes `app-release-rotated.apk` beside the Gradle output. Verify all platform ranges with Android SDK Build Tools before publishing:

```powershell
apksigner verify --verbose --print-certs .\app\build\outputs\apk\release\app-release-rotated.apk
```

Firebase Authentication and any Google API configuration that checks signing fingerprints must include the SHA-1 and SHA-256 fingerprints for each signer accepted by the app. The debug build and CI debug artifact continue using the standard Android debug key; use the locally rotated and hybrid-signed APK for distribution.
