# Remote Jam browser guests

Tap **Start a Car Jam** in Listen Together to create a party, request host-only controls and open the first browser invite when connected. The standard Create and Join options remain available for synchronized listening. The host can hide individual invites, inspect confirmed requests from active guest slots, move a song to the next position or remove a unique track from Up next. Native
participants keep the existing playback synchronization and source entitlement
rules. Browser guests can request songs from an active host, but are not
native listening members and do not receive audio.

For another passenger, choose **New guest invite** under Remote Jam.
Once the encrypted relay room is connected, scan or share the QR/link. A
browser guest needs neither BitChord nor a music-provider account; artwork
falls back to placeholders in this version. Enter a song or artist name,
then request a song from the returned results. The host continues to control
transport and volume. Every request is appended; a successful reply is sent
only after the native party's queue confirms the track. A timed-out or
uncertain submission must not be automatically retried.

There can be five independently invited browser guests. Each invite has its
own unguessable room, owner capability, and AES-256-GCM fragment key, valid
for one browser connection at a time for a maximum of six hours. This design
uses Ride Companion's existing encrypted Cloudflare relay without changing
the upstream Go party server or requiring Proxmox. The host can revoke any
invite, and closing/switching the native party, losing host authority, or
losing the native party connection also revokes all guest invites. If the
network prevents revocation, the closed host socket prevents requests and
the relay room expires. No native party token, private library, account,
raw catalog responses, external artwork URLs or audio bytes are sent to the
browser. Search is the existing anonymous song metadata lookup; guest
commands are strictly limited to search, browse-free song requests,
category/state refresh, avatar selection and advisory votes on confirmed upcoming guest requests. Do not forward the link to someone you do not trust.

The QR uses the relay's existing rider page with `?mode=jam`. The legacy
page can search and queue; on that page buttons for unsupported transport
actions may still be visible, but the host rejects them. The companion page
update understands `mode: "jam"`, optional `categories`, `canBrowse`, and
`requests` state fields to present the request-only experience. The newer
page's deployment is separate from this APK. There is no audio in the guest
page, and no synchronized browser playback or vote-to-skip capability;
native devices continue using the existing native protocol.

Verification: host controller tests use local mock WebSockets and synthetic
party state and metadata. The tests verify encryption, a browser Web Crypto
fixture, allowed actions, refusal of arbitrary IDs and private metadata,
request replay, queue-echo acknowledgment, refusal of unconfirmed duplicate
requests, and revocation when the native host leaves. Android full-build and
physical-device testing, and deployment of the updated guest page, are
separate release gates.

## Using Jam on a ride

Tap Jam on Now Playing (enable the Listen Together button in settings if previously hidden).
Give each passenger a separate invitation. Browser guests can choose an animal
avatar without uploading a photo. Each invite gets one reversible vote per
upcoming passenger request. Votes never change playback or queue order.
The driver can move a song to the front using Play next.

Picks alternate among active guests, using other search matches by an artist
they requested. Within each guest's picks, artists from higher-voted requests
come first. There may be no picks until matching songs are available.
The page receives only passenger requests, suggestions, and now playing,
never the rest of the driver's queue or another rider's search text.

At drop-off, end all guest invites before inviting new riders. This forgets
avatars, suggestions and votes. Already queued tracks remain in the player.
