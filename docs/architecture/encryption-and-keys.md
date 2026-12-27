# Encryption and keys

## Intended constraints

SQLCipher is the intended local database encryption approach. Android Keystore and Apple Keychain are the intended platform-specific key-storage integrations. Use reviewed cryptographic libraries and platform facilities; do not implement cryptographic primitives.

Authentication, device authorization/revocation, key rotation, and archive decryption are separate concerns. A cloud provider that can decrypt content must not be described as an end-to-end encrypted service.

## Required behavior to design

The implementation design must define key creation, wrapping, access control, unlock, rotation, revocation, backup/restore, migration, and failure behavior. It must explain which key material is device-bound and what recovery options exist. An unrecoverable encryption key can make archive data permanently inaccessible; communicate that risk clearly before users rely on a recovery model.

## Undecided

Algorithms, key hierarchy, wrapping format, biometric policy, backup exclusion/inclusion, multi-device enrollment, recovery material, and rotation procedure are not yet selected. Do not treat the intended platform integrations as proof of a secure design. See [the key recovery spike](../spikes/key-wrapping-and-recovery.md).
