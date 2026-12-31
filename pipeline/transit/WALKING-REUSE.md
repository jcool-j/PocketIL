# Reusing the verified walking graph across timetable updates

Recommendation: keep the complete regional pedestrian graph as a separately
retrievable, content-addressed object. Keep install and rollback atomic for the
logical generation, even if download and installed storage are separate. This
is a design recommendation, not a downloader change or a codec selection.

1. An authenticated catalog pins the exact generation manifest and the walking
   transport object. The generation manifest pins the canonical path, byte size
   and SHA-256 of every installed walking file. Include the GraphHopper schema,
   build profile/config and graph coverage in version compatibility checks.
2. A timetable update may reuse already installed graph bytes only if every
   expected file matches and the profile, schema and coverage are compatible.
   Compute and validate the timetable's directed transfer table against that
   exact graph and the exact derived stop ID mapping, even on graph reuse.
3. Verify both components during staging before changing the generation pointer.
   A walk graph that is absent, old, damaged or wrong-profile must not be quietly
   swapped in. Leave the prior complete generation intact and expose retry or
   download; never use car routing or straight-line transfers as a substitute.
4. Hold references from current, rollback and open-reader generations. Reclaim
   the shared graph only when there are no references. Never update graph files
   in place. If physically deduplicating on one filesystem, prevent writes to
   shared objects and test cleanup, ENOSPC and crash behavior before relying on
   it. A first design can reuse downloads and still copy verified local bytes.
5. Keep Deflate as the existing supported transport until an Android decoder and
   installation test clears cold install, extraction time/peak memory, low disk,
   interruption, nonce or manifest mismatch, and rollback on representative
   handsets. A better compression ratio alone is not an Android deployment test.

The existing car and foot graphs are not interchangeable. A future fresh joint
build could be tested separately, but coupling modes would affect the already
working car path and update schedule. Regional or tiled foot graphs would also
need coverage and route parity tests, including paths that leave and re-enter a
region, barriers, disconnected components and both endpoint snap rules.
