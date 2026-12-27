# Spike: Encrypted sync and conflict model

- Status: Not run
- Evidence: None recorded

## Question

Can optional sync preserve local-first operation, confidentiality, provenance, and well-defined conflict/deletion behavior under interrupted and concurrent device activity?

## Validation plan

After product-owner authorization, prototype with synthetic data. Document the threat model, encrypted payload and server-visible metadata, device enrollment/revocation, concurrent updates, attachment transfer, retries, offline deletion, backup retention, and restore/key recovery behavior. Confirm whether any provider can decrypt; describe the result accurately.

## Exit criteria

Reproducible evidence covers concurrent edits, interrupted transfer, deletion propagation, restore, and provider visibility. No spike has passed; provider and protocol remain undecided.
