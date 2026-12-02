# Changelog

Versions of this fork (dagga/plugin-Freetalk). The previous version is the official build0013.

## 0.1-RC2 (version 15)

No change to the code of the plugin since 0.1-RC1.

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
