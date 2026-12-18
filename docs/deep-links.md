# Deep-Link Manifest Lab & Inspection

Skyfall includes a pure-Kotlin binary `AndroidManifest.xml` (`AXML`) parser (`BinaryManifestReader`) and resolver (`DeepLinkInspector`), exposed both as an on-device **Deep-Link Lab** UI and over all control transports.

## Discover Manifest Declarations (`app/deep-links`)

Parses base and split APK manifests directly via `PackageManager` without launching the target app:

```json
{"id": "dl-1", "method": "app/deep-links", "params": {"package": "dev.skyfall.portal"}}
```

Returns declared `ACTION_VIEW` intent filters (`activity`, `targetActivity`, `enabled`, `exported`, `callable`, `actions`, `categories`, `autoVerify`, `data`, `source`).

## Resolve Candidate URI (`app/deep-link/resolve`)

Queries Android's `PackageManager.queryIntentActivities` without launching:

```json
{
  "id": "dl-2",
  "method": "app/deep-link/resolve",
  "params": {
    "package": "com.example.app",
    "deepLink": "https://example.com/orders/42"
  }
}
```

Rejects exposed `file://` URIs outside `/system/` with the `file_uri_exposed` warning and `callable: false`.
