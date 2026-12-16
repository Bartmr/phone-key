# Phone Key HTTP API

The app runs a small HTTP server that allows you to use the keys stored in the Android
Keystore, without them ever leaving the device.

The server starts automatically when the app starts and keeps running while it's alive. Android may stop the process while the app is in the background; reopen the app to restart the server.

The API is plain HTTP with no authentication or authorization. Protection comes from the socket being bound to the device's loopback interface: only code on the phone or a host with an `adb forward` for that port can reach it.

## Base URL

```
http://127.0.0.1:<port>
```

- Default port: `8765`
- Configurable in the app settings (allowed range `1024`-`65535`)
- The server binds to `127.0.0.1` only. It is not reachable from the local
  network or the internet. To reach it from a computer, forward the port with
  `adb forward tcp:<port> tcp:<port>`.

## Client example

```bash
# Forward the port (once per connection)
adb forward tcp:8765 tcp:8765

# List keys
curl -sS -X GET http://127.0.0.1:8765/keys

# Sign "hello" with a key
curl -sS -X POST http://127.0.0.1:8765/keys/<id>/sign \
  -H 'Content-Type: application/octet-stream' \
  --data-binary 'hello'
```

A complete client implementation is available in
[`examples/ssh-agent`](../../examples/ssh-agent/README.md).

## Endpoints

## `GET /keys`

Returns every key present in the app's Android Keystore.

### Request

No body is required and any body is ignored.

```bash
curl -sS -X GET http://127.0.0.1:8765/keys
```

### Response

`200 OK`

```ts
interface ListKeysResponse {
  /** List of key entries. Can be empty. */
  keys: KeyEntry[];
}

interface KeyEntry {
  /** Stable UUID of the key, used with `/keys/{id}/sign`. */
  id: string;

  /** Display name of the key, as shown in the app. */
  name: string;

  /** JCA key algorithm reported by Android Keystore, e.g. `EC`, `RSA`, `AES`, `HmacSHA256`. */
  algorithm: string;

  /** Key size in bits (curve order for EC, modulus for RSA). `0` if unknown. */
  keySize: number;

  /**
   * Bitmask of allowed purposes:
   * - `1` - `ENCRYPT`
   * - `2` - `DECRYPT`
   * - `4` - `SIGN`
   * - `8` - `VERIFY`
   * - `32` - `WRAP_KEY`
   *
   * For example, `12` means `SIGN` and `VERIFY`. A key is usable with
   * `/keys/{id}/sign` only if it is asymmetric and has the `SIGN` bit set.
   */
  purposes: number;

  /** Allowed digests, e.g. `["SHA-256"]`. Empty if not configured. */
  digests: string[];

  /** Allowed RSA signature paddings: `PKCS1`, `PSS`. */
  signaturePaddings: string[];

  /** Allowed encryption paddings: `OAEPPadding`, `PKCS1Padding`, `NoPadding`, `PKCS7Padding`. */
  encryptionPaddings: string[];

  /** Allowed block modes: `ECB`, `CBC`, `CTR`, `GCM`. */
  blockModes: string[];

  /** DER-encoded X.509 `SubjectPublicKeyInfo`, Base64. `null` for symmetric keys. */
  publicKeyBase64: string | null;
}
```

---

## `POST /keys/{id}/sign`

Signs the supplied bytes with a key stored on the phone. The private key never
leaves the device.

### Request

The key is selected by the `{id}` path segment, using an ID from `GET /keys`.

The request body is the raw bytes to sign, sent as `application/octet-stream`.

A signing request requires the user to approve it. Allow a minute until timeout.

### Response

`200 OK`

The response body is the raw signature bytes, sent as
`application/octet-stream`.

If the user denies the request, the server replies with a `403`.

If the key ID is unknown, the server replies with `404`.

If the key exists but is not a private key entry (e.g. a symmetric key), the
server replies with `400`.

If the key requires user authentication but the secure lock screen has been
removed, the key is permanently invalidated by Android and the server replies
with a `410`.

The key cannot be used again and must be deleted and recreated.

If another command is in progress, the server will reply with a `409`.

If signing fails for any other reason, the server replies with `500`.

---

## `POST /keys/{id}/encrypt`

Encrypts the supplied bytes with a key stored on the phone. The key material never
leaves the device.

### Request

The key is selected by the `{id}` path segment, using an ID from `GET /keys`.

The request body is the raw plaintext bytes, sent as `application/octet-stream`.

Optional query parameters select the cipher configuration. They must match the
capabilities configured on the key:

- `blockMode` (AES only): one of the key's allowed block modes, e.g. `GCM`, `CBC`,
  `CTR`, `ECB`. Defaults to `GCM` when available, otherwise the first allowed mode.
- `padding`: `NoPadding`/`PKCS7Padding` for AES, or `OAEPPadding`/`PKCS1Padding`
  for RSA. For AES the default depends on the block mode (`NoPadding` for
  `GCM`/`CTR`, `PKCS7Padding` when available for `CBC`/`ECB`); for RSA it defaults
  to `OAEPPadding` when available, otherwise `PKCS1Padding`.
- `digest` (RSA OAEP only): one of the key's allowed digests, e.g. `SHA-256`.
  Defaults to `SHA-256` when available.

For AES modes that use an IV (`GCM`, `CBC`, `CTR`), the server generates a random
IV and returns it in the `X-IV` response header, Base64-encoded.

Encryption requires user approval, except for RSA encryption, which only uses the
public key and is performed without prompting.

### Response

`200 OK`

The response body is the raw ciphertext bytes, sent as `application/octet-stream`.

For AES modes that use an IV, the response includes an `X-IV` header with the
Base64-encoded IV needed to decrypt:

```
X-IV: <base64>
```

If the user denies the request, the server replies with a `403`.

If the key ID is unknown, the server replies with a `404`.

If the key cannot encrypt (unsupported algorithm, missing `ENCRYPT` purpose, or
invalid/disallowed cipher parameters), the server replies with a `400`.

If the key requires user authentication but the secure lock screen has been
removed, the key is permanently invalidated by Android and the server replies
with a `410`.

If another command is in progress, the server will reply with a `409`.

If encryption fails for any other reason, the server replies with `500`.

---

## `POST /keys/{id}/decrypt`

Decrypts the supplied bytes with a key stored on the phone. Decryption requires
user approval.

### Request

The key is selected by the `{id}` path segment, using an ID from `GET /keys`.

The request body is the raw ciphertext bytes, sent as `application/octet-stream`.

Query parameters:

- `blockMode`, `padding`, `digest`: same meaning and defaults as for
  `/keys/{id}/encrypt`. They must match the parameters used to encrypt.
- `iv`: Base64-encoded IV returned in the `X-IV` header by `/encrypt`. Required
  for AES `GCM`, `CBC`, and `CTR`; must not be supplied for `ECB` or RSA.

### Response

`200 OK`

The response body is the raw plaintext bytes, sent as
`application/octet-stream`.

If the user denies the request, the server replies with a `403`.

If the key ID is unknown, the server replies with a `404`.

If the key cannot decrypt (unsupported algorithm, missing `DECRYPT` purpose,
invalid/disallowed cipher parameters, missing/malformed `iv`, or ciphertext that
cannot be decrypted), the server replies with a `400`.

If the key requires user authentication but the secure lock screen has been
removed, the key is permanently invalidated by Android and the server replies
with a `410`.

If another command is in progress, the server will reply with a `409`.

If decryption fails for any other reason, the server replies with `500`.
