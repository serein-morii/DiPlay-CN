# Video backlog recovery contribution

Adaptation author and vehicle tester: 寒叙 (@Hanxu4131). Source: the independent BYD CarPlay adaptation and DiPlay issue #159.

This patch changes recovery already present in DiPlay. A single delayed frame no longer forces a decoder rebuild. Growing backlog is observed for 750 ms, with a 1.5-second hard bound. Loss of a reference chain discards only its queued frames and preserves the next configuration or Surface change. A keyframe made obsolete by slow codec startup is discarded while keeping the newly created codec and requesting a fresh keyframe. Copied PCM releases its MediaCodec output slot before a potentially blocking AudioTrack write.

The source implementation was installed and observed on a 2023 BYD Tang DM-i Champion Edition / controller-platform 21, including simultaneous navigation, music, instrument projection, Dudu, L1Mini and driving recording. The remaining receive stalls were not solved: the observed comparison used different driving scenes and loads. Do not describe this as a complete stutter fix, or as a Smart Guardian fix. This port to current upstream has not had a separate vehicle acceptance test.

No network configuration, Wi-Fi credentials, vehicle identifiers, runtime authentication assets, third-party packages or private logs are included. DiPlay branding and application ID are unchanged.

## Video decoder lifecycle guard

Author: 寒叙 (@Hanxu4131). On the same Tang, creating and releasing video decoders sometimes hung. **Video decoder lifecycle guard (experimental)** under Advanced → Media ports the guard from that build. It is off by default and applies at the next connection. This port has not been run in a car.

With the switch on, DiPlay starts and releases its video decoders one at a time, and a waiting release goes before a new start. A start that finds another one busy waits up to 750 ms, keeps the current decoder, and tries again a second later. Between creating, configuring, starting and publishing a decoder, DiPlay checks that the stream is still open and that the previous step took no longer than five seconds; if not, the new decoder is released. The guard cannot cancel a native call that never returns: until it returns, other video starts and releases wait too. Audio, calls, the microphone and the frames of a running decoder do not pass through the guard. Nothing changes with the switch off.

In a diagnostic report, the video decoder line ends with `lifecycleGuard=true` while the switch is on, and every deferred start adds `video lifecycle admission deferred;` with the step that was busy and how long it had run.
