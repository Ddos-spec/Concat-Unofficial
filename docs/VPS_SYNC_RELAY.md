# Optional Self-Hosted Wi-Fi / WAN Sync Relay (Cgroups-Capped)

Concat's Desktop <-> Mobile project sync (`concat-server/src/pair.rs` & Android `DesktopLink.kt`) works directly over local Wi-Fi using ephemeral self-signed TLS and QR certificate fingerprint pinning.

For cross-network ("relay") sync when the phone and workstation are behind separate NATs, you can optionally run a minimal TLS TCP forwarder on an existing VPS (such as a constrained 4–8 GB host sharing Coolify/Traefik) with strict Docker cgroups resource limits so it cannot trigger OOM kills against core services.

## Mandatory Docker Cgroups Resource Limits

Never run an uncapped relay container on a shared host:

```bash
docker run -d \
  --name concat-sync-relay \
  --restart unless-stopped \
  --memory=512m \
  --memory-swap=512m \
  --cpus=0.5 \
  --pids-limit=64 \
  --read-only \
  -p 9443:9443 \
  alpine/socat \
  TCP-LISTEN:9443,fork,reuseaddr TCP:<WORKSTATION_OR_TUNNEL_HOST>:9443
```

## Security Invariants

1. **End-to-End TLS Pinning Preserved:** The relay only forwards opaque TLS frames; certificate verification still checks the SHA-256 fingerprint from the QR code (`PinnedFingerprintVerifier` / `DesktopPairing`).
2. **Per-File SHA-256 Verification:** `pull_shared` and `push` validate streaming SHA-256 digests (`sha256-after-file`) inside `DesktopLink.kt` and `pair.rs` regardless of transport.
3. **Bounded Memory:** `--memory=512m --cpus=0.5 --pids-limit=64` guarantees bounded RAM and CPU footprint under `docker stats`.
