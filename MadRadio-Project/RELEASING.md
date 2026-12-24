# Releasing MadRadio

Public builds are published as GitHub releases on `iopusl/madradio`: a signed Android
APK plus the Linux `.deb`.

## Signing key (one-time setup)
Android only installs an update if it's signed with the **same key** as the installed
copy. Losing the key or its password means existing users can't update.

The key and its password live **outside the repo**:

| File | What |
|---|---|
| `~/.madradio/madradio-release.jks` | The release key (PKCS12, alias `madradio`, RSA 4096, ~27-year validity) |
| `~/.madradio/keystore.properties` | Tells Gradle where the key is and its password |

`keystore.properties` format (both passwords are the keystore password):
```
storeFile=/home/<you>/.madradio/madradio-release.jks
storePassword=...
keyAlias=madradio
keyPassword=...
```
Keep both files `chmod 600` and backed up (password manager + offline copy). Never commit
them; `.gitignore` also blocks `*.jks` / `*.keystore` as a safety net.

To create a new key (only for a brand-new app identity), run this in a regular terminal,
since the password prompt needs a real TTY:
```sh
keytool -genkeypair -v -keystore ~/.madradio/madradio-release.jks -alias madradio \
  -keyalg RSA -keysize 4096 -validity 10000
```
Anyone can read the certificate's name fields from the APK, so use a handle, not a real name.

`app/build.gradle` reads `keystore.properties` if it exists; without it,
or if it's incomplete, `assembleRelease` still builds, but as `app-release-unsigned.apk`.

## Cutting a release
1. Bump `versionCode` (+1) and `versionName` in `app/build.gradle`.
2. Build and test:
   ```sh
   ./gradlew testDebugUnitTest assembleRelease
   ```
3. Verify the signature:
   ```sh
   $ANDROID_HOME/build-tools/35.0.0/apksigner verify --print-certs \
     app/build/outputs/apk/release/app-release.apk
   ```
4. Build the Linux package: `cd ../MadRadio-Linux && ./build_deb.sh`.
5. Tag and publish:
   ```sh
   git tag v<version> && git push origin v<version>
   gh release create v<version> \
     MadRadio-Project/app/build/outputs/apk/release/app-release.apk#MadRadio-<version>.apk \
     MadRadio-Linux/build/madradio_<linux-version>_all.deb
   ```

## Debug vs release on a device
Debug builds are signed with the machine-local debug key, so a release can't install
over a debug build (or the other way round). Switching means uninstalling first, which
deletes the app's data: stations order, alarms, history, Last.fm login, and the
recordings in `Android/data/com.radiostream/files`. Back that folder up first.
Debug-only diagnostics (`run-as` to pull the database) don't work on release builds;
the log file in `Android/data/.../files/madradio.log` still does.
