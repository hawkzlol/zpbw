# Full final26.4 native lane

This build targets Minecraft 26.4 exactly. Both maintained builds use the
top-level `productVersion` in `native-targets.json`. The client archive check
uses the Gradle user home selected for this build.
Use Java25 and this root's pinned Gradle9.8/Loom1.19.7 wrapper. The maintained
entry point is python tools/verify_supported_native.py from public-repo.

Source ownership is explicit: canonical Regular26.3 behavior, four unchanged
26.4 UI adapters, the inspected unchanged RC1 motion adapter, and one final
identity. Locks, verification metadata and official/derived archive checks gate
all compilation and packaging. No test-only window/input code is shipped.

Historical pre2/RC1 roots and sealed payloads stay separate and unmodified.
Local final builds do not authorize publication or ordinary-client operation.
See evidence/final264-20261208 in the parent workspace for the final-game delta,
source/dependency receipts and exact-artifact runtime qualification.
