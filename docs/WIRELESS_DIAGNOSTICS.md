# Wireless startup diagnostics

When a wireless connection stalls, reproduce it once and export DiPlay's diagnostic report while it is still connecting. Startup observations are emitted immediately after Bonjour starts, every ten seconds, and at session activation or teardown. They observe the connection without changing its address family, handshake, timeouts or retries.

The report includes:

| Field or event | Meaning |
| --- | --- |
| `authenticated`, `wifiConfigs`, `startRequests` | Completed Bluetooth authentication and sent Wi-Fi/start-session messages. Sending does not prove the iPhone accepted the configuration. |
| `ipv4Usable`, `ipv6LinkLocal`, `ipv6Scoped` | Addresses currently available on the hotspot interface; address literals are omitted. |
| `wireless endpoint` | Address count, chosen family, the families offered in order (`families=`), actual listener port, channel and security sent in the wireless start request. `offerAll=true` means **Send the iPhone both IPv4 and IPv6 addresses (experimental)** was on in Settings → Advanced for this attempt. A single family with `offerAll=true` means DiPlay had only one address to offer, as on a first Wi-Fi Direct attempt. |
| `p2pGroup`, `sameGroup`, `reportedP2pClients` | Android's current P2P group and client-list observations. A callback timeout or inaccessible API is recorded explicitly. |
| `bonjourAdded`, `bonjourResolved`, `bonjourAddressMismatch` | Discovered CarPlay control services, resolved endpoints, and endpoints without an address matching the selected listener family. Zeros indicate no observed service events; they do not prove no multicast packets arrived. |
| `control probe stage` | Attempt to connect to the iPhone's control endpoint, established TCP, and sent `/connect` request. |
| `control probe failed after` | Last completed probe stage and exception class for each failed attempt. Exception messages and endpoint identities are omitted. |
| `connectProbe2xx`, `lastProbe` | Successful HTTP response count and latest probe outcome. |
| `airplay TCP accepted`, `tcpAccepted` | Incoming TCP reached DiPlay's AirPlay listener. This alone does not prove CarPlay negotiation succeeded or identify the peer as the selected iPhone. |
| `airplay control request/response` | Fixed method/route category, byte counts and response status for protocol negotiation. Payloads, headers, query strings and unknown path values are omitted. Frequent feedback/command traffic is excluded. |
| `airplay SETUP ports` | The event (TCP), timing and keep-alive (UDP) ports that the session SETUP gave the iPhone. |
| `airplay control ended without an event connection` | The iPhone reached the session SETUP but never connected to the event port. `waitedMs` is the time since SETUP. |
| `wireless address family` | The family that carried a session (`proven=`), and after a failed attempt the family the next one publishes (`flip` or `kept`) with the cause. `flip skipped`: nothing to choose, because the hotspot has one family or the iPhone came over the one that was not published. |
| `iap2 availability` | Decoded wired/wireless/theme availability flags, without transport identifiers. Malformed metadata is logged without changing the existing reply behavior. |
| `sessionActive`, `waitingFor` | Whether AirPlay established a session and the next startup milestone still missing. |

## Interpreting an incomplete connection

- Authentication and start messages, with zero Bonjour resolution and zero AirPlay TCP: inspect Wi-Fi association, multicast discovery and selected address-family reachability. These logs do not distinguish those causes conclusively.
- Resolved control endpoint, followed by `CONNECTING` failure: inspect TCP reachability and source-interface/address-family binding.
- `REQUEST_SENT`, followed by a response timeout: TCP worked, but the control endpoint did not return a usable response in time.
- Incoming AirPlay TCP, followed by an authentication or SETUP error: use the safe request/response milestones to identify the failing protocol exchange.
- `airplay control ended without an event connection` with `waitedMs` near 30000: the control port is reachable but the event port is not. Check whether a firewall on the head unit drops high ports of that address family (#1408). The `wireless address family` line after it shows which family the next attempt uses.

After a requested Bluetooth handoff, the 45-second watchdog keeps a session whose
tunneled iAP2 channel never became ready only when the session has shown that it
works: either a main-screen video frame rendered, or the iPhone sent decrypted main
audio (types 100, 102 or 103) or a decrypted main-screen video frame (type 110) and no
main-screen surface was attached at any point during the session. The second case
covers CarPlay hidden behind another app, where no frame can render, with or without
music playing (#1215). Once a main-screen surface was attached without a frame
rendering, received audio or video is not enough, even if CarPlay was left again before
the watchdog fired. Session establishment alone can also occur with a black screen and
does not prevent timeout recovery.

Only video frames (opcode 0) with content count as received video. An iPhone that never
draws anything keeps the main-screen stream open with 128-byte messages about once a
second (opcode 2, no body; `Receive: video packets=5 bytes=640` per 5 s, #249 and #975).
Those do not count, so such a session still times out unless the iPhone sends audio.
Codec configuration (opcode 1), frames that fail decryption and cluster video (type 111)
do not count either. One frame is enough, because a still screen sends few more. DiPlay
does not check what the frame shows or whether a decoder accepts it.

The line `wireless handoff timed out waiting for tunnel iAP2 readiness` is logged
when the watchdog fires, before either outcome. A kept session logs
`wireless handoff fallback after rendered video`,
`wireless handoff fallback after iPhone audio while CarPlay is hidden` (also when both
arrived) or `wireless handoff fallback after iPhone video while CarPlay is hidden`,
keeps the Bluetooth bootstrap (it is the only iAP2 channel, carrying NowPlaying, route
guidance and call updates) and reports `STEP handoff/fallback`, explicitly
recording that tunneled iAP2 is unavailable. The bootstrap is released only if
the tunnel becomes ready later; `STEP handoff/complete` remains reserved for that
tunnel-ready path. A session that is not kept logs
`wireless handoff found no working session: ...` with `session`, `renderedFrame`,
`audio`, `video`, `screenAttached` and `screenAttachedDuringSession`, showing which
proof was missing, and then reconnects. The fallback does not confirm the connection in
saved history without the existing authenticated-tunnel proof.

Not covered: a session kept on audio or video while hidden stays kept. If CarPlay is
opened later and the screen is black, the watchdog does not run again, so the user has
to reconnect.

## Association limits

Wireless CarPlay's local Wi-Fi transport can coexist with cellular internet. A missing Wi-Fi indicator/checkmark is not proof of failed association, and manually joining the hotspot is not required for normal CarPlay.

The public Android P2P client list may omit legacy Wi-Fi stations. Therefore the report explicitly keeps `association=unknown` and `legacyClients=not_exposed`, even when the list is empty. Manual and local-only hotspots report `association=not_exposed`. Conclusive association or raw multicast diagnosis may still need device-side AP diagnostics or a packet capture supplied separately; this logger does not claim to capture packets.

All new report events use counts, fixed categories and exception classes. The existing credential/payload redaction remains enabled.
