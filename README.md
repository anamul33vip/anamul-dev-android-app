# ANAMUL DEV Android app

This is a native Android WebView wrapper for the published ANAMUL DEV website. It opens `https://devyasin2-zbsop9c5.manus.space/`, keeps site navigation inside the app, opens external links in Android's normal link handler, supports file selection for web uploads, and sends file downloads to Android Downloads.

The app requests network access only. It does not collect location, contacts, or microphone data. The site may require a Manus login while its visibility is private; make the website public from its publish visibility control if general visitors should use the app without signing in.

## Build

GitHub Actions builds the signed release APK from the `main` branch and uploads `app-release.apk` as a workflow artifact. The private repository requires these Actions secrets:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded release keystore.
- `ANDROID_KEYSTORE_PASSWORD`: keystore password.
- `ANDROID_KEY_PASSWORD`: key password for alias `anamuldev`.

The repository's workflow does not publish an APK to a public release. The website owner copies the verified APK into the website's public download directory before it is linked from the site.

The upload key is needed to sign future updates. Keep a separate secure backup; losing it means existing installs cannot receive an in-place signed update under the same Android package ID.
