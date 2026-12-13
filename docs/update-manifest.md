# Hox update manifest

Hox reads one static JSON manifest, and only that file, to learn about app and
model updates. The canonical address is:

```text
https://oddbitlab.com/update.json
```

If that file cannot be fetched, Hox tries:

```text
https://github.com/OddBitLab/hox/releases/latest/download/update.json
```

For either address Hox also fetches the same address plus `.sig` and verifies
the detached Ed25519 signature before reading the JSON. The signature is the
base64 encoding of the 64-byte Ed25519 signature over the exact manifest bytes.
The public key embedded in Hox is the raw 32-byte key whose base64 form is:

```text
C6UVFboQvhuLenla5RLuTwGM0sCFxlFR3pRJbD3jj6o=
```

A missing signature, a malformed signature, or a signature that does not
verify means the manifest is ignored. Hox never looks for the private key.
The publisher signs a manifest with:

```sh
scripts/sign-update-manifest.sh update.json private-key.pem
```

The manifest and every file it names must be hosted under
`https://oddbitlab.com`, under `https://github.com/OddBitLab/` (including the
redirects GitHub uses for release assets), or under
`https://huggingface.co/OddBitLab/`. Hox rejects entries hosted anywhere else.
Requests are plain GET requests with `User-Agent: Hox/<version>` and carry no
user, device, install, or counter identifier.

## Top-level shape

```json
{
  "schema": 1,
  "updated": "2026-12-13T00:00:00Z",
  "platforms": {},
  "models": [],
  "beta": {}
}
```

Unknown fields are ignored. A malformed required field makes the whole
manifest invalid and therefore silently produces no update. `schema` must be
`1`. `updated` is informational.

`beta` is optional and may contain `platforms` and `models` in the same shape
as the stable sections. Beta entries are only used when the person has turned
on "Try new versions early".

## Platform entries

`platforms` may contain `android`, `windows`, and `linux`. Each entry has:

- `version`: display version, such as `0.4.0` or `3.9.0`.
- `version_code`: positive integer. Android compares this with its own
  version code; desktop keeps it as release metadata.
- `url`: HTTPS download URL for the update file.
- `size`: exact file size in bytes.
- `sha256`: lowercase hexadecimal SHA-256 of the file.
- `min_os`: minimum operating system version. Android uses the integer SDK
  level; desktop uses a display string.
- `changelog`: localized release notes.

A platform entry is applicable only when it is newer than the running app and
the device meets `min_os`. Android also requires `version_code` to be higher
than the installed version code before download or installation.

## Changelog entries

`changelog` is an object with optional `en` and `fr` members. Each language is
an object whose optional section names are exactly:

- `New`
- `Better`
- `Fixed`
- `Changed`
- `Worse or removed`

Each section is an array of short strings. Empty sections may be omitted.
These are the same sections used by the bundled changelog.

## Model entries

Each item in `models` describes one model family update:

- `id`: stable model identifier, for example `mox`.
- `version`: display version.
- `engine`: object with `architecture` (the GGUF `general.architecture`
  string, such as `cohere_v2`) and `version` (integer engine/format version).
- `min_app_version`: minimum app version that can use this model.
- `what_is_better`: optional localized object like `changelog`, with `en` and
  `fr` arrays or sectioned text; Hox displays the localized text before the
  download.
- `variants`: array of downloadable builds.

Each variant has:

- `name`: short variant name, such as `phone-q4_0`, `desktop-q4_k_m`, or
  `bf16`.
- `platforms`: array containing one or more of `android`, `windows`, and
  `linux`.
- `min_ram_mb`: minimum device RAM in MiB.
- `url`: HTTPS model file URL.
- `size`: exact file size in bytes.
- `sha256`: lowercase hexadecimal SHA-256 of the file.

Hox only offers a model whose architecture and engine version it supports and
whose `min_app_version` is not newer than the running app. It chooses the best
variant for the current platform that fits the device RAM and shows that
variant's size before downloading. If the model cannot run on this app
version, Hox instead explains that Hox must be updated first.

After a model download is verified, Hox tests it once with the bundled public
English speech clip before switching to it. The previous model remains
available for rollback until the person deletes it in the Models screen.

A complete example is in [`update.example.json`](update.example.json).
