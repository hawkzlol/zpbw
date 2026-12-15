# Private Minecraft 26.4 RC1 lane

This is the complete Regular 1.0.6 product on exactly `26.4-rc-1` (Fabric's
normalized descriptor predicate is `=26.4-rc.1`). It is private groundwork,
not a release. The stable 26.2/26.3 lanes and pre2 verification/visual products
remain independent.

With Java 25 and Python available, from this directory run:

```powershell
./gradlew.bat clean test build --console=plain --no-daemon --no-configuration-cache
```

Use the repository's development-build reservation protocol before building
while the private stress owner is active. Do not remove another owner's lease.
`--offline` works once the pinned dependencies are cached. The lane wrapper
pins Gradle 9.8.0 and its official distribution SHA-256. Loom 1.19.7 handles
RC1's `3.4.3-mojang` LWJGL version; older stable-lane tool pins are unchanged.

`source_routes.py` selects the full canonical production inventory, replacing
only the native identity, motion Mixin and four RC1-compatible UI adapters.
Dependency locking and Gradle checksum verification are strict. Before
compilation, `verify_inputs.py` checks all four resolved classpaths, exact
official-client bytes, processed archive contents and native class ownership.
`check` also runs `verifyRc1Product`, checking the install descriptor, complete
compiled/shipped classes, public APIs, registry, resources and fixture exclusion.
The sources archive preserves selected sources at their actual owner paths.

Outputs are under `build/libs`; provenance is in `build/verified-inputs.json`
and `build/product-receipt.json`. Building or passing unit tests does not
qualify prediction/recovery. The exact JAR needs separate native runtime proof.
The private December 6 checkpoint is in the workspace's
`evidence/rc1-full-port-20261206/REPORT.md`.

RC1's audiovisual explosion handler is left entirely native. Absolute motion
is wrapped at its original application; additive motion enters recovery before
the original velocity read and lets vanilla perform its add/application once.
The existing source-pose/recovery baseline is retained. Its freshness during
pending/dependent generations remains an explicit runtime qualification gate;
neither a saved pose nor a callback name establishes an authoritative base.
No outbound retention/release/replay policy was changed by this lane.
