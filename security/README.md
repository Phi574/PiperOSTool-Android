# Application integrity

PiperOS Tool verifies the installed APK and splits against the locally pinned signing lineage. The SDK and Services have independent signing identities. Their Binder endpoints also check their own identity and existing caller pins.

The policy in this directory contains public certificate fingerprints only. Its detached RSA signature is verified using the public certificate bundled in the app, whose SHA-256 fingerprint is pinned in code. Never commit keystores, passwords, private keys, or local signing properties.

To update the policy, edit the JSON and run the following locally with the release key configured in `~/.android/PiperOS/signing.properties`.

```powershell
& 'C:\Program Files\Android\Android Studio\jbr\bin\java.exe' scripts/SignIntegrityPolicy.java
```

The script updates the public signature and app assets. Publish the JSON and signature together to this repository's master branch when releasing a policy change. Preserve their exact bytes. The app checks the signed GitHub policy when available. For older published repositories it can compare the public source pins over HTTPS as an informational fallback. An unavailable network does not block offline use.

Release minification is currently disabled to preserve Android framework callbacks on affected devices. Client-side checks and obfuscation can be modified by an attacker controlling the device or APK. Keep secrets and sensitive authorization decisions on a trusted server. Stronger remote assurance requires a server-side attestation design and a trusted verification backend.
