# Ride Companion Listen Together on Proxmox

Use the matching fork backend at the same Git tag as the Android client. This
server synchronizes party metadata and clocks; it does not host or relay audio.
Clients independently use their authorized music sources. It is single-instance
and in-memory (restarting discards current parties). The default account labels
are client assertions, not verified Google identity; party bearer tokens protect
membership after joining. Keep the service private or use conservative limits
and share party codes only with intended participants.

## Deploy to a dedicated guest, not the hypervisor

Stop and identify an unused unprivileged Debian/Ubuntu LXC or VM, its storage,
bridge, and the existing HTTPS reverse proxy before allocating one. Start with
1 vCPU, 512 MiB RAM, 4 GiB disk. Build from the exact reviewed tag using the Go
version in `backend/go.mod`; do not modify existing containers or host firewall.

```sh
cd backend
go test ./...
go vet ./...
CGO_ENABLED=0 go build -trimpath -o server .
```

On the dedicated guest, install the binary to `/opt/bitchord-jam/server` as
root-owned 0755. Create a non-login `bitchord` system user and use the included
`backend/deploy/bitchord-jam.service` as a starting point. Set
`JAM_PUBLIC_ORIGIN` to the chosen verified HTTPS hostname and
`JAM_MAX_PARTIES=20`; leave `JAM_ALLOWED_ORIGINS` empty for native apps.
Set `JAM_TRUST_PROXY=true` only if network access to port 8000 is restricted to
the trusted reverse proxy and the proxy overwrites the forwarded client header;
otherwise leave false. Enable the service with systemd. Expose only HTTPS via a
dedicated virtual host and proxy all paths, including `/healthz`, to the guest's
private port 8000. Do not use a fabricated proxy health response. Avoid exposing
port 8000 or Proxmox management on the internet. Enable TLS and validate DNS
before setting any app default.

Verify both `/healthz` and `/api/time` externally, then test two synthetic
clients on this service (create/join, authenticated WebSocket ping, pause/seek,
leave), not on the public upstream server. Do not log party tokens or credentials.
On Android and TV, open Listen Together, change the custom server address to the
verified HTTPS origin, and test with two devices. The fork's working public
default remains a fallback until a self-hosted endpoint is confirmed live.
