# Changelog

Versions of this fork (dagga/plugin-Freetalk). The previous version is the official build0013.

## 0.1-RC5 (version 18)

Performance: Freetalk calls WoT much less often, never while it holds its database lock when it
can avoid it, and writes much less to its database.

### Changes

- Scores and trusts from WoT are cached for 5 minutes, including the absence of a value, for all
  identities of a node. The cache existed but was never read. A thread page asks WoT once per
  author instead of up to 7 times per message (#34, #39).
- Before adding or rechecking messages of a subscribed board, and before subscribing to a board,
  Freetalk gets the score of each author once, without holding any lock. The web interface, FCP,
  NNTP and the fetchers no longer wait for WoT while messages are added (#35, #40).
- The fetcher of old message lists searches its candidates once per run, in the database first,
  and asks for scores only for identities which have such a list. It no longer searches all
  identities after each finished fetch, nor while WoT is disconnected, which logged an error per
  identity (#36, #41).
- The hourly import of identities from WoT no longer writes and commits every known identity:
  about 4,000 commits per hour less on a real node (#37, #42).
- Freetalk subscribes to the message lists of the own identities and of the identities with a
  score of 0 or more only, instead of every identity with the Freetalk context. They are taken
  from WoT once per hour, one call per own identity (#38, #44).

### Changes for users

- A new identity is fetched at the next hourly update instead of as soon as it is imported. A
  rating which makes the score of an author cross 0 takes effect within minutes.
- `TODO.md` is no longer part of the repository (#43).

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 46 tests.
- Two connected isolated nodes (fred 1507, WoT 0.4.5 build0021): Freetalk subscribed to no other
  identity until WoT knew it, then to exactly the one with score 100; a thread posted on one node
  was shown on both.

### Known limitations

- Those of 0.1-RC4.
- On a network too small to confirm that data does not exist, the fetcher of old message lists
  logs "Route not found" errors, as before.

## 0.1-RC4 (version 17)

### Fixes

- Startup: Freetalk uses its own copy of db4o, renamed to the package `plugins.Freetalk.db4o`,
  instead of sharing the db4o of the node with the other plugins. Freetalk or another plugin which
  uses db4o, e.g. Freereader, could fail to load with a `NullPointerException` in db4o when the node
  started them at the same time (#5, #30). Waiting for WoT to start (#7) stays.
- Database: the file keeps the original names of db4o, so existing databases open, and stay
  readable by earlier versions.

### Changes

- Build: Gradle compiles db4o itself instead of running the Ant script of db4o. The build fails
  if a class uses `com.db4o`. The fred JARs can be given with `-PfredOutput`.

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 41 tests.
- Databases written, written to and defragmented by this version and by an earlier one are read
  with the same content by both.

### Known limitations

- Those of 0.1-RC3, except #5.

## 0.1-RC3 (version 16)

Fixes of bugs found while testing 0.1-RC1. Each one has its own unit test, unless noted.

### Fixes: FCP

- `PutMessage`: `ParentID` without `ParentThreadID` is refused, as the comment in the code said,
  instead of silently creating a new thread. `ParentThreadID` is now documented (#22).
- `PutMessage` can reply in a thread whose first message is missing, like the web interface (#24).
- `SubscribeToBoard` and `UnsubscribeFromBoard` reply on success: `SubscribeToBoardReply` with
  `Subscribed=true`, `UnsubscribeFromBoardReply` with `Unsubscribed=true` (#16).
- `ListThreadMessages` works without `ThreadID`, as documented (#20).
- `GetMessage` with an unknown `MessageIndex`: the error names the index; its description was
  `null` (#18).
- Messages which arrive after Freetalk was terminated are not processed anymore (#14).

### Fixes: web interface

- GET `/ChangeTrust` and `/IntroduceIdentity` without `TaskID` caused HTTP 500 (#15). Checked on an
  isolated node.
- The outbox showed the messages of all own identities instead of the logged-in one (#17).
- Quoting: a tag attribute followed by text without a space swallowed the text, for example
  `[quote author="x"]text` or `[url uri=X]link[/url]` (#19).
- A reply dated before its parent (wrong clock) was shown before it. Only the display changes (#25).

### Fixes: other

- Creating an own identity with given URIs did not report a failure to store it (#21). The error
  case was not reproduced.
- NNTP: the port is a setting, `NNTP.Port` on the settings page, 1199 by default (#23). Checked on
  an isolated node.

### Changes for FCP clients

- A client which sent `ParentID` alone got a new thread; it now gets an error (#22).
- `SubscribeToBoard` and `UnsubscribeFromBoard` now send a reply (#16).

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 40 tests.

### Known limitations

- Those of 0.1-RC1, except the fixed bugs above.
- Not fixed: `SubscribedBoard.mDescription` shadows `Board.mDescription` (the fix would change the
  database format, and no query uses the field); `DatabaseClosedException` messages at node
  shutdown if WoT stops first (not reproduced).

## 0.1-RC2 (version 15)

No change to the code of the plugin since 0.1-RC1. Tagged on the branch `release-0.1-RC2`.

### Changes

- Build: Gradle initializes the db4o submodule itself, so a clone made without `--recursive` builds,
  and `./gradlew clean` works on a fresh clone. Taken from xor's fork (#26).
- Version: real version 15, marketing version "0.1-RC2".

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI).

## 0.1-RC1 (version 14)

Goal (issue #3): run Freetalk on a node built from the official `next` branch of hyphanet/fred
(build 1507), with the current Web of Trust (build0021), by changing only Freetalk.

### Fixes

- Startup: Freetalk waits until WoT is running before it opens its database. Loading sometimes
  failed with a `NullPointerException` in db4o: 10 failures in 550 starts before, 0 in 550 after
  (#7).
- WoT: Freetalk talks to WoT through `FCPPluginConnection` instead of `PluginTalkerBlocking`, which
  could deliver a reply to the wrong caller and blocked for 10 minutes when WoT was reloaded (#8).
- NNTP: unloading Freetalk with the NNTP server enabled hung, and the node needed 102 s to stop
  instead of 4 s. If binding the port failed, the server thread looped forever (#9).
- Own messages: a message you posted was not shown in its board after it was inserted (#11).
- FCP: creating a thread with `PutMessage` failed with a `NullPointerException` (#1).
- Tests: `WoTMessageManagerTest.testThreading()` failed on fast machines (#10).

### Other changes

- Version: real version 14, so that fred does not take this JAR for the official build0013.
  Marketing version "0.1-RC1" (#13).
- Build: Gradle wrapper 8.14.5 (#12).
- CI: works again, on Linux with Java 8, 11, 17 and 21 (#12).

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI).
- Two isolated nodes on fred `next` with the JVM options of the official `wrapper.conf`, Java 21:
  start, identities and trust, threads and replies by the web interface, FCP and NNTP, unloading
  and reloading Freetalk, reloading WoT, node shutdown. Most of it also on Java 11, 24 and 27.
- Real network, two nodes: a message posted on one node is shown in its board about 5 minutes after
  its insertion. A message from the other node had not arrived yet when this version was tagged:
  before it can be fetched, Web of Trust must publish the author's identity with the Freetalk
  context, which it does 1 to 3 hours after the change.

### Known limitations

- Not tested: Java 17 and 25 on a node, Java 8 on a node, Windows, macOS.
- WoT was tested as the WebOfTrustTesting plugin and loaded from a file, not as the official
  WebOfTrust plugin.
- Freereader also uses db4o and starts at the same time: the startup race with it is not covered
  (#5).
- Java 27 warns that db4o writes `final` fields by reflection; a later Java may refuse it (#6).
- Bugs which were found but not fixed yet are planned for 0.1-RC3.
