# Aperture Extension

Companion Android & Android TV extension bridge APK for **Aperture**.

Provides a versioned IPC `ContentProvider` (`com.aperture.extension.provider`) so Aperture can:
- Check bridge availability and protocol version (`ping`)
- Sync and store extension repository URLs (`list_repos`, `add_repo`, `remove_repo`)
- Discover installed external manga/anime extension APKs (`list_extensions`, `discover_external`, `sync_installed`)

## Protocol

- **Package**: `com.aperture.extension`
- **Authority**: `com.aperture.extension.provider`
- **Protocol Version**: `1`
- **Supported Backends**: `js_plugin`, `mangayomi`, `lnreader`, `legado`, `external_apk`, `stremio_http`

Keep `ExtensionBridgeContract.kt` synchronized with Aperture's client contract.

## Build

```bash
./gradlew :app:assembleDebug
```
