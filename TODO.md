# TODO Freetalk

State as of 2026-12-06. Released: 0.1-RC4 (tag `v0.1-RC4`, `f991e864`). The code of `modernize` (last code
commit: `d44df440`) is on the fork, not merged. The working copy has stayed on `master`.

## In progress: tests on the local node

Freetalk (`build0013-853-g4687`, same code as `d44df440`) is loaded from `dist/Freetalk.jar` and is stored
in `freenet.ini`.

- [ ] Log in at `http://127.0.0.1:8888/Freetalk/` and check that the identities arrive. WoT knows 4,245
      with the Freetalk context, 4,140 of them with a score of zero or more.
- [ ] See whether real old messages are still on the network (may take hours or days).
- [ ] Post a test message. **Public**: the first message adds the context "Freetalk" to the identity in WoT.
- [ ] Check posting with the normal delays (5 to 15 min or more before sending): never proven.
- [ ] Try Settings > "Download messages of authors which are not linked to the Web of Trust?". Disabled by
      default. One search per hour, the first one after a few minutes.
- [ ] Check that the Freetalk menu is shown by the fred-ng interface.
- [ ] Watch the load: about 4,140 additional USK subscriptions.

### Precautions

- `./gradlew clean` in this directory deletes `dist/`, and thereby the JAR which the node reloads at
  startup. A build from `master` would overwrite it with an older version. Copy the JAR elsewhere, or build
  in another directory.
- Do not reload WoT while Freetalk is running: it can block for up to 10 min (see lot 2).
- If WoT or Freetalk is missing after a restart of the node, see "Loading fails at startup" below.
- The database is `~/Freenet/Freetalk/Freetalk.db4o`, format 4. A JAR of `master` will refuse it.
- To go back: unload Freetalk on the Plugins page.

## Loading fails at startup

WoT or Freetalk sometimes does not load when the node starts (`NullPointerException` in db4o): 1 of 8
starts with unmodified Freetalk, too few for a reliable rate. Both share the db4o of `freenet-ext.jar`.
Since 0.1-RC4 Freetalk uses its own db4o (`plugins.Freetalk.db4o`, #30), so it is not affected anymore; the
race between WoT and other plugins which use db4o, e.g. Freereader, cannot be fixed in Freetalk.

- [ ] Issue: https://github.com/dagga/fred-ng/issues/256 (plugin class loader of fred-ng: options and next
      steps).

## Does Freetalk need changes for WoT?

Unmodified Freetalk (`473222b4`) works with WoT 0.4.5 build0021 on isolated nodes. Only creating a thread by
FCP failed. Apart from that, see the loading problem above.

- [ ] Draft PR with only that fix: https://github.com/dagga/plugin-Freetalk/pull/1
- [x] Branch `wot-adaptation` (local, not pushed): `b35af3af` + `562a4433` (wait for WoT before opening the
      database, point 2 option A) + `b80d4d09`/`4c174d0c` (FCPPluginConnection, point 3). Results in the
      issue comment of 2026-12-01: startup failures 10/550 -> 0/550.
- [x] Real node runs `modernize` + option A (branch `local-test-wot`, `dd1fb63d`) since 2026-12-01 19:49.
      Previous JAR: `dist/Freetalk.jar.bak-20261201-194948`, config: `~/Freenet/freenet.ini.bak-20261201-194948`.
- [ ] Test thread "Freetalk test 2026-12-01" on `mul.test`: inserted after 25 min, not visible in the board
      80 min later. Statistics: 429 known messages, 2 downloaded, fetch queue empty. Investigate.
- [x] Freereader shares db4o too and starts with Freetalk: not covered by option A. Option B (branch
      `db4o-relocate`) merged as #30 on 2026-12-06, A kept too: both. Released in 0.1-RC4, issue #5 closed.
- [x] Official `next` (issue #3): works on Java 11/21/24/27 with the official JVM options. Two fixes from
      `modernize` added to `wot-adaptation` (now `eec079e1`). JAR: `~/IdeaProjects/freetalk-jars/`.
- [x] Issue #4: old messages are gone from the network (expected). Own thread not fetched back: race in
      fred's USKSparseProxyCallback, fixed in Freetalk on branch `own-list-visible` (`0478d81c`).
- [x] Real node since 2026-12-02 02:47: `modernize` + option A + own-list fix (branch `local-test-wot`,
      `e50d3e68`). Previous JAR: `dist/Freetalk.jar.bak-20261202-024447-A`. `logger.priorityDetail` was raised
      for some Freetalk classes, then cleared on 2026-12-02 (back to `logger.priority=WARNING` only).
- [ ] Issue #6: Java 27 warns that db4o writes final fields.
- [ ] Issue for all changes to Freetalk needed for WoT (Freetalk only, including a Freetalk-side fix for
      the loading problem): https://github.com/dagga/plugin-Freetalk/issues/2

## Releases

- 0.1-RC1 = fork `master` with #1, #7 to #11, #12 (CI) and #13 (version 14, "0.1-RC1", CHANGELOG.md).
  Tagged `v0.1-RC1` on `96669d40`. (The older tag `version-0.1-RC1` is xor's Freetalk 0.1-RC1 of 2011-02-03.)
  Released 2026-12-02: GitHub pre-release https://github.com/dagga/plugin-Freetalk/releases/tag/v0.1-RC1,
  files and CHK keys in RELEASES.md (#27, `bc961829`) and `~/IdeaProjects/freetalk-jars/releases/v0.1-RC1/`.
  Local node: runs 0.1-RC3 (version 16) since 2026-12-02 22:20, reloaded without restarting the node (unload,
  replace `dist/Freetalk.jar`, load from file with the plugins page form and `fileonly=on`). Kept its database.
  Backups: `dist/Freetalk.jar.bak-20261202-221550-minimal`, `~/Freenet/Freetalk/Freetalk.db4o.bak-20261202-221550-minimal`.
- 0.1-RC2 = the PRs which are still open after RC1, if any. #26 merged 2026-12-02 (`f6b19c83`, from xor's fork: Gradle
  initializes the db4o submodule, `clean` works on a fresh clone, CI and README adapted). The other
  commits of xor/master only change the README: not taken. Open point: the `-src.zip` of a release
  does not build with Gradle outside git (`git describe`), see RELEASES.md.
- 0.1-RC3 = fixes of the remaining bugs ("Known bugs, not fixed" below), one small PR each.
  #14 to #25 merged into the fork's `master` on 2026-12-02 (last: `f7b4eacc`), after testing their
  combination locally (40 unit tests pass). Not tagged, no version change yet.
- RC2 tagged `v0.1-RC2` on `664dcf6a`, branch `release-0.1-RC2` from `f6b19c83` (version 15). RC3:
  PR #28 (version 16, CHANGELOG RC3 + RC2) merged as `33571287`, tagged `v0.1-RC3`. Both released
  2026-12-02: files on Hyphanet, GitHub pre-releases, RELEASES.md entries by PR #29.
  Issues #2, #3 and #4 closed on 2026-12-02 (done in RC1). Still open: #5 (Freereader race), #6 (Java 27).
  release-artifacts.sh: fcp_put.py could miss the node's PutSuccessful and wait forever; it now asks for
  the request status every 60 s. KEEP=1 reuses built files and inserts that already succeeded.
- 0.1-RC4 = #30 (own db4o, fixes #5) + #31 (version 17). Tagged `v0.1-RC4` on `f991e864`, released
  2026-12-06: files on Hyphanet, GitHub pre-release, RELEASES.md entry by PR #32. Tested on the isolated
  node `node40` (fred 1507, WoT + Freetalk RC4 + Freereader): 20 starts, 0 failures; not deployed on the
  local node (decided 2026-12-06). `build-minimal.sh` builds the renamed db4o since RC4 (Gradle renames the
  sources, javac -source/-target 8 like db4o's build.xml); old version: `build-minimal.sh.bak-20261206`.
  Still open: #6 (Java 27).
- Since 2026-12-02 ~19:00 three agents work on it: 1 = RC1 (merges, waits for the test between two
  real nodes, tag `v0.1-RC1`, JAR, Hyphanet insert, GitHub pre-release) then checks RC2; 2 = RC3 FCP
  bugs; 3 = RC3 web/display/other bugs. Agents 2 and 3 only open PRs, no merge.
- Every release gets an entry in `RELEASES.md` (repo root, added by a small PR right after the tag):
  short English description, then Hyphanet CHK links + SHA-256 of the JAR, the zipped sources (with
  the db4o submodule) and the zipped diff from the previous release. Made by
  `~/IdeaProjects/freetalk-jars/release-artifacts.sh TAG PREVIOUS_TAG` (files in
  `~/IdeaProjects/freetalk-jars/releases/TAG/`; FCP scripts in `~/IdeaProjects/freetalk-jars/tools/`).
  0.1-RC1: previous = `build0013`.

## Goal: release 0.1-RC1 (reference: issue #3), strictly necessary only

Content: `master` + #1, #7 to #11 (= branch `minimal`) + #13 (version 14, "0.1-RC1"). Decided 2026-12-02:
version 14 so fred does not take it for build0013; tag `v0.1-RC1` on the fork's `master`; only blocker is
the test between two real nodes. Everything else of #3 goes to "known limitations" in the release notes.

1. [x] Test between two real nodes: accepted by the user on 2026-12-02 evening. Observed: own message
       visible 5 min after insertion. The other node's message had not arrived yet (WoT publishes the
       identity with the Freetalk context 1 to 3 h after the change). CHANGELOG.md says so.
2. [x] #12 (CI, Linux only, Java 8/11/17/21) merged into the fork's `master` on 2026-12-02 (`78bbca34`).
3. [ ] Rebase #1, #7 to #11 and #13 on `master` (done 2026-12-02, force-pushed), check CI, merge them
       (#13 last).
4. [ ] Tag `v0.1-RC1` on `master`, build the JAR from the tag, insert it on Hyphanet.
5. [ ] GitHub release `v0.1-RC1`: JAR, SHA-256, CHK key, changes (the 6 fixes), known limitations: Java 8,
       17, 25 not tested; WoT tested as WebOfTrustTesting; #5 Freereader race; #6 Java 27 warnings;
       macOS/Windows not tested at runtime.

## Minimal JAR (official Freetalk + fixes for current WoT and hyphanet `next`)

Branch `minimal` (`c1391cc9`, on the fork) = `master` + PRs #1, #7, #8, #9, #10, #11, nothing else.
JAR: `~/IdeaProjects/freetalk-jars/Freetalk-minimal-c1391cc9.jar`, built by
`~/IdeaProjects/freetalk-jars/build-minimal.sh` against `freenet-1507.jar` (also compiles against
`freenet-ng.jar`). Unit tests pass on Java 21.

- [x] Deployed on the local node on 2026-12-02 16:40 (loads after ~4 min, waiting for WoT). Previous JAR:
      `dist/Freetalk.jar.bak-20261202-164001-modernize`, previous database (format 4, refused by
      `minimal`): `~/Freenet/Freetalk/Freetalk.db4o.format4-20261202-164001`.
- [x] Inserted on Hyphanet (SHA-256 `69a77985...6273`):
      `CHK@1UW4SFY3fMyn1iFIiU~jUQyimNNdVLtYevoAFst5h2Y,UOcvWMA1uyH6-Ku8gLipIL0oEvPHCwIO8a4GNEYKtRo,AAMC--8/Freetalk.jar`
- [x] Deployed on the second test node (fresh database), loaded from the key above.
- [x] Local node: own thread "Test #n+1" in `mul.test` posted ~17:00, inserted 17:11, visible in the board
      17:16 (fix #11 works with the minimal JAR).
- [ ] Message of the second node visible on the local node (expected through WoT identity discovery:
      Freetalk refreshes identities at most once per hour). Its identity: `Taylor_Morgagni`,
      `AOjc2uyXNs2epoDLuQv-zOjimfFzdqhsZYYUm6nrdr4`, score 8 from `hernic` (rank 3). At 17:18 the local
      WoT did not have the "Freetalk" context on it yet (only Introduction, Sone). (Another identity
      with the same nickname exists: `Jj5LuT8k...`, not ours.)
- [ ] Post on one node, read on the other.

## Small PRs on the fork (opened 2026-12-02)

One fix each, based on `master`. CI failed on all of them, and on #1, before compiling Freetalk:
`ci-tests.yml` runs `freenet.node.Version`, which has no `main()` anymore in fred.

- [ ] #7 `wait-for-wot`: wait for WoT to start before opening the database (option A).
- [ ] #8 `fcp-plugin-connection`: FCPPluginConnection instead of PluginTalkerBlocking.
- [ ] #9 `nntp-shutdown-fix`: deadlock at shutdown, infinite loop if binding failed.
- [ ] #10 `test-threading-fix`: `testThreading()` failing on fast machines.
- [ ] #11 `own-message-visible`: own message not shown after posting.
- [ ] Branch `ci-fred-version` (`b9d8f0ed`): reads the fred version from the manifest instead. Pushed to
      the fork. CI still fails one step later: the runners now have Gradle 9.9.2, which refuses
      `sourceCompatibility = targetCompatibility = 8` at project level in `build.gradle` (line 5).
      `modernize` avoids it with a Gradle 8.14.5 wrapper. Done: wrapper added (`e82bb8e8`), CI uses
      `./gradlew` (`dfea8cbf`). Run 46922049241: Ubuntu and Windows pass on Java 8/11/17/21. macOS jobs
      never started (no runner available), rerun requested. PR #12 opened. Once it is merged into the
      fork's `master`, rebase #1 and #7 to #11 on `master` so their CI runs.

## Lot 2: new FCP API (3 to 5 days)

- [ ] Replace `PluginTalkerBlocking` by `FCPPluginConnection.sendSynchronous()`. It can deliver a reply to
      the wrong caller, and waits for 10 min if WoT is reloaded (12 blocked threads, node shutdown in 102 s
      when tested).
- [ ] Move the FCP server of Freetalk from `FredPluginFCP` to `ServerSideFCPMessageHandler`.

## Lot 3: WoT event-notifications (3 to 6 weeks)

Contact xor before starting: it is the work announced in his README.

- [ ] Use the `FCPClientReferenceImplementation` of WoT, subscribe to Identities and Scores.
- [ ] Keep scores and trusts locally (currently two blocking FCP calls per displayed message).
- [ ] Measure the initial synchronization: `Subscribe` does not filter by context.
- [ ] Replace the hourly polling of WoT. In `GetIdentitiesByScore` rely on `Amount`, not on
      `Identities.Amount`, which is 1.
- Do not merge branch `event-notifications` (2011).

## Known bugs, not fixed

FCP:
- [ ] `PutMessage`: `ParentThreadID` is not documented, and `ParentID` alone creates a new thread without an
      error, although the comment in the code says that an exception is thrown. RC3: PR #22.
- [ ] `PutMessage` cannot reply in a thread whose root is missing (the web interface can). RC3: PR #24.
- [ ] `SubscribeToBoard` and `UnsubscribeFromBoard` send no reply on success. RC3: PR #16.
- [ ] `ListThreadMessages` fails without `ThreadID`, although it is documented as optional. RC3: PR #20.
- [ ] `GetMessage` with an unknown index returns the description `null`. RC3: PR #18.
- [ ] `FCPInterface.handle()`: `return` is missing after "Plugin is terminated". RC3: PR #14.

Web and display:
- [ ] GET `/ChangeTrust` and `/IntroduceIdentity` without `TaskID`: HTTP 500. RC3: PR #15.
- [ ] The outbox shows the messages of all own identities. RC3: PR #17.
- [ ] `Quoting.java`: a tag attribute followed by text without a space swallows the text (also
      `[url uri=X]link[/url]`). RC3: PR #19.

Other:
- [ ] `SubscribedBoard.mDescription` shadows `Board.mDescription`: a query on it fails. Not in RC3: the fix
      changes the database format, and no query on `master` uses the field.
- [ ] `WoTIdentityManager.createOwnIdentity` (with URIs) rolls back without rethrowing. RC3: PR #21 (error
      case not reproduced).
- [ ] NNTP port 1199 is hardcoded. RC3: PR #23 (setting `NNTP.Port`, default 1199).
- [ ] `DatabaseClosedException` errors at node shutdown if WoT closes first (noise). Not in RC3: not
      reproduced on 2026-12-02.
- [ ] A reply dated strictly before its parent (wrong clock) is shown before it. RC3: PR #25 (display only).

Authors not linked to WoT (only on `modernize`, not on `master`: not in RC3):
- [ ] Their nickname is always "Unknown". It should be read from their WoT XML.
- [ ] They cannot be rated from Freetalk: WoT does not know them.
- [ ] The rule which refuses authors was only checked on isolated nodes: no unit test with a fake WoT. The
      same applies to adding the context with the first message.

## Not verified

- [ ] JDK 8 (none available here), Windows, macOS, Eclipse.
- [ ] GitHub CI: never run. Java 25 was added to it without checking that fred compiles there.
- [ ] Messages between a 1507 node and a fred-ng node.
- [ ] Introduction puzzles of WoT (none available during the tests).
- [ ] JDK 26 and later (db4o writes to `final` fields by reflection).

## Later

- FMS gateway or import: set aside.
- Extractor for old `Freetalk.db4o` databases: only if a backup exists.
- Replacing db4o in Freetalk: estimated at 2 to 3 months, H2 preferred. To be decided with lot 3, see the
  issue above.
- Lot 5: fewer USK subscriptions, modern FProxy pages, REST API for the fred-ng interface.
- Propose the fixes upstream, to hyphanet or xor: nothing was proposed yet.

## Isolated test nodes

Scripts and dependencies are in `~/IdeaProjects/freetalk-test-nodes` (see its `README.md`). The nodes have
to be created again: the old ones, in `/tmp`, were not kept.

## After a restart of the machine

The temporary worktrees of earlier sessions were pruned on 2026-12-06; merged local branches were deleted.
The worktrees of the branches are in a temporary directory in `/tmp`. The commits are safe in `.git` (and
`modernize` on the fork). If `/tmp` was emptied: `git worktree prune`.
