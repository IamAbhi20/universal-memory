# Spike: Key wrapping and recovery

- Status: Not run
- Evidence: None recorded

## Question

Can the intended database key be protected on Android and iOS while providing clearly described device migration and recovery behavior without overstating recoverability?

## Validation plan

Evaluate platform Keystore and Keychain behavior for creation, access control, backup/restore, reinstall, device migration, revocation, and key rotation. Define a recovery scenario and demonstrate both successful restore and unrecoverable-key failure without using production user data.

## Exit criteria

A reviewed design and reproducible platform evidence explain key ownership, wrapping, recovery limits, and permanent-loss cases. Until then no recovery guarantee is established.
