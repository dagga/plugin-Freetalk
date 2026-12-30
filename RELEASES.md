# Releases

Files of each release of this fork, published on Hyphanet. Load the plugin JAR from the Plugins page of
your node ("Load a plugin from Freenet") with its key. The changes are listed in CHANGELOG.md. The source
archives are for reading and comparing. To build a release, use a git clone of its tag: the Gradle build
needs git.

## 0.6 (2026-12-30)

Search in the messages (#238), and files which are attached to messages (#239). The database of 0.5 is used
as it is. To update from 0.3 or older, start 0.4.1 once before. See CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.6.jar (plugin) | `392bbd8e4d7f6e60f15565a485864ffc96ab21577cb3996ff20bce33f96bb79a` | `CHK@rMVuaaF9oZWYaYulRPRXQoAgSS7Gs8q0XksMB225574,agxl3GlfI8xrtNNCnOMD9aDRNVTlyixO47DV1CZY1mI,AAMC--8/Freetalk-0.6.jar` |
| Freetalk-0.6-src.zip (sources) | `b83d8971eabb413a032d1d497d94993dd8f0895958ca2d176282ab5bdd6d17c1` | `CHK@i1gHLhIMivUI99UVwPMyRa2aq9C9znLHSuYr0itzZ2A,azA9~gx~ds3Vq7BPPnUWPI754Z1iQJwIScz717ziiI4,AAMC--8/Freetalk-0.6-src.zip` |
| Freetalk-0.5-to-0.6.diff.zip (diff from 0.5) | `cd5566eb39fe380fec7c9330a4b62b71b3368be6ec686b5be8794efd13a83f5d` | `CHK@Uip2vDdd6GNLSWjNPyZRrnhANEYZmvsjvVzJfGXcsTY,3RQfefF8XoKKvR82QS72oxcwGSo4AikxIgCYgdttMtQ,AAMC--8/Freetalk-0.5-to-0.6.diff.zip` |

Tag `v0.6` (`f8f35f25`). Diff from 0.5: 84 files changed, 10216 insertions(+), 202 deletions(-).

## 0.5 (2026-12-28)

Losing the database does no permanent damage anymore: Freetalk keeps verified copies of it, and repairs it at
startup (#81). db4o is removed (#208): to update from 0.3 or older, start 0.4.1 once before. See CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.5.jar (plugin) | `2c9bc4b071822dca7f5461503e1f065fb7d3170a814fb14c8b9a38eb66fc272d` | `CHK@vpYnrrXGK7~jlCuUCV2HwAd885JzSeytYdDNlHzLdeM,d4W04JdpaC4zdEqzsnsuXSo8EvlsOm~n9G4CTE-b-RA,AAMC--8/Freetalk-0.5.jar` |
| Freetalk-0.5-src.zip (sources) | `5f5c55fbcf153665d7c58bae00964074c2a9438f9365ea8d0b67335575dfd6db` | `CHK@IazESNaf6VX2X4YJ-TorWim~95ZC0POaeTUQlJzZGYQ,-gKmdaFKb4DxRC-KHHf-aoI37vJbZtgUtRpX3iWUahk,AAMC--8/Freetalk-0.5-src.zip` |
| Freetalk-0.4.1-to-0.5.diff.zip (diff from 0.4.1) | `15fe649b5f661c7cf8f5b966ce247cdf37b62d3f4b9abe1ed89811537d7d8cfa` | `CHK@mOQJz5dGVCu3vjYDmE3R2HjLZQG83B6wzjZANJqGQAM,50BEkJWvgZQvc3LORQDm1ca1NeJDKARhA2D1j~dPAb0,AAMC--8/Freetalk-0.4.1-to-0.5.diff.zip` |

Tag `v0.5` (`0bc21b35`). Diff from 0.4.1: 80 files changed, 4245 insertions(+), 1955 deletions(-).

## 0.4.1 (2026-12-27)

For users who receive no messages, probably because their node is slow: Freetalk fetches the message lists of
the authors directly, instead of only searching for them (#215, #216). The database does not change. See
CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.4.1.jar (plugin) | `4ceb7c77c28f1ba19abef584c797239cbeb30b2625d570a6fdf5ef9e414fc72a` | `CHK@iv3uz14PRBE-3gZ-RAAdF3lg7odWgVZWkO9vy4BZjvo,SdZZL3oyPb5HXyO~zV6DcT4LpyrjZl4BJlwV3gPPIOw,AAMC--8/Freetalk-0.4.1.jar` |
| Freetalk-0.4.1-src.zip (sources) | `8e602d89b27ac31fe09e16870b10e4659639695bc4e84a32a6a0b8491be47bbd` | `CHK@ldSsIVps337U9WRHntGENArnJhBTvO6ZxBKM9mnunSQ,aJvdCFkAgVXmPEZrKVSSjmkFEbO7BG-FLQ~LN6Vor3g,AAMC--8/Freetalk-0.4.1-src.zip` |
| Freetalk-0.4-to-0.4.1.diff.zip (diff from 0.4) | `66101024908c3c53fa99dfc489b7bc050138c4b7fddcb772af6ecb8681c83cbe` | `CHK@8M9jsUkgWC4ogRb-RbLnynPdkQOTpgTnWJShvukKzGU,TCMX49b6sEkoKbKj8dLIJb2jqf443fqg7OlN7U0mkI4,AAMC--8/Freetalk-0.4-to-0.4.1.diff.zip` |

Tag `v0.4.1` (`740724a4`). Diff from 0.4: 6 files changed, 226 insertions(+), 18 deletions(-).

## 0.4 (2026-12-27)

Freetalk stores its data with H2 instead of db4o, and copies the old database at the first start (#81). Do
not skip this version if you want to keep your data: 0.5 will be without db4o (#208). The web interface is
new (#175). Java 11 or later is needed. See CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.4.jar (plugin) | `32b834e27d8078f63f0e776bf832427642390f67e3a83df01c240e56f2dcc01a` | `CHK@-5u~5YAFDJLXmdMcpDA8e8u3eYXbId5rzI425NV4PXo,N6BatnwS~RIBGRwe~fy6a2zwEXpyS46zhTZQkJySXZs,AAMC--8/Freetalk-0.4.jar` |
| Freetalk-0.4-src.zip (sources) | `bc329b64b72a218bd624aaa72176944fefbb8e8a23f3fa917ced4fcc3ea31ba7` | `CHK@HdxonmeKtoPldPZa20LmabSo~zG28DhxnTy3fb5DfbA,d9zAwz8xqnIl7v0CTw3wupFUQDHe2UPoKxqvxvHhqrk,AAMC--8/Freetalk-0.4-src.zip` |
| Freetalk-0.3-to-0.4.diff.zip (diff from 0.3) | `b820b740efae5dcfd03cc5750a02edf8986937c1df84406407734af90e99e753` | `CHK@lqqIJlemNSZgjAwkC--jFQZVY2H~i0VryPMlpa1hGTo,on5Oe6jGhsAhfBF4KJz80jUgpqfDcVYnGw4zlDTnBN0,AAMC--8/Freetalk-0.3-to-0.4.diff.zip` |

Tag `v0.4` (`737bfdd3`). Diff from 0.3: 149 files changed, 11850 insertions(+), 2353 deletions(-).

## 0.3 (2026-12-24)

A new user finds the recent messages of the other authors: Freetalk publishes the index of the latest
message list of each own identity in WoT (#152), and looks for the lists of the others from that index
or from the one a reply refers to (#153), instead of from index 0. Message lists and messages not found
8 times over at least 19 days are no longer retried (#154). The database format stays 4, see
CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.3.jar (plugin) | `7e90df7313c77006f37a4c14bc1666ff3d23a3af4390d126c9ece37de47bc21f` | `CHK@joV970JnshxUPI-5w6YtoDbJG2RaBr2~pOMZ7KJNqeo,ho-kt~A1GqOafK59ddoXziss1MhjEtv~raIpgo~o7gc,AAMC--8/Freetalk-0.3.jar` |
| Freetalk-0.3-src.zip (sources) | `b231968f560b750e0a5e271a5b55c9941bdf9deeab568fbbd0ac76e8607d9327` | `CHK@WpU-XPgRV2MT7w5u6vUYYERCJkWDNvQcdC7x21aHKQQ,FU0GPgCt7maP8br6dsRwAuGQTYeQcI2u07U2K0ncNs8,AAMC--8/Freetalk-0.3-src.zip` |
| Freetalk-0.2-to-0.3.diff.zip (diff from 0.2) | `d460e82d22334935729ed95e407b482ab02aacd3272a5b767896791e1081561c` | `CHK@UOFIaXzLK8T-tjkTU29DXu~OgW73qdPzl2fuJ5JVUH8,HLpU5u2cxHsoPuMgl74wrEmbfS9j5F2S3QIWSoSAXWc,AAMC--8/Freetalk-0.2-to-0.3.diff.zip` |

Tag `v0.3` (`77c253fd`). Diff from 0.2: 20 files changed, 1313 insertions(+), 19 deletions(-).

## 0.2 (2026-12-16)

Messages are written in Markdown instead of BBCode (#121): headings, lists, tables, links, footnotes and
more; images only from Freenet keys and never raw HTML. The web interface works on small screens, with
the dark FProxy themes and with screen readers (#83). The database format stays 4, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.2.jar (plugin) | `bbf94a12fa22927276295f6503fec3f9fdbd918cbad580539995cbd008a7b132` | `CHK@DBmmKdTa~4lX3lDyDk8xXO8j8YM7ACQh-tSS6ygwuAc,imAhVxbg3LWU4ErPcK5tfk2Sv36Ejepxrqcif4P3K9U,AAMC--8/Freetalk-0.2.jar` |
| Freetalk-0.2-src.zip (sources) | `01fce07de3dbee009b8017f49b5a1a54a4b281baced9a2272efa9c7e12f63c50` | `CHK@wWEaCSdWQWDVfkzwvp2fPQlQDsoF6eawo5F5TH5dctY,LnI7HQ0x-q7NDS~GrdIeVSSDD5Wg-jqfPuGAfA0e03g,AAMC--8/Freetalk-0.2-src.zip` |
| Freetalk-0.1.2-to-0.2.diff.zip (diff from 0.1.2) | `5ce5cf63caa385517617550314fc9ce835523679c90b494c13d6cbfaf91950bf` | `CHK@rcA5TWYsCSGU-mu~eigm85hGSaDSnOYotSXcgNFbTZg,yszaI9FXnarVLwm3JL1TEFRkELz-ekWjdiLxLrG0Bh0,AAMC--8/Freetalk-0.1.2-to-0.2.diff.zip` |

Tag `v0.2` (`e66db87e`). Diff from 0.1.2: 55 files changed, 5612 insertions(+), 713 deletions(-).

## 0.1.2 (2026-12-13)

The first message of a new author is no longer delayed by hours or days (#117): Freetalk no longer
stores an empty "ghost" message list 0 for the identities which have not posted yet, and deletes the
ones stored by the versions before at startup. The database format stays 4, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1.2.jar (plugin) | `117de11b08bb10f277a6344cc2a9a41d372e14834943ab007de14698aa748ab6` | `CHK@HdV8T8CQTH0~Xny1MKjecVqPmMq8s~M7YswzkMhRCZw,TxAZebnkrxH0ziyHQqoQocB1ZRQ5RVd6iI47fNf4LHs,AAMC--8/Freetalk-0.1.2.jar` |
| Freetalk-0.1.2-src.zip (sources) | `d15ab786d07f144763f98fcb961910b7bcffe09dc62fc350961252d1e20bc426` | `CHK@KE8KoO6NoEVCVoaVovTYwGv2x4urX4WVXHKzGsWhZTM,cEwMTABFMKwqJ1k-Wld16s5AepbdhYp3hf~F~uYxwac,AAMC--8/Freetalk-0.1.2-src.zip` |
| Freetalk-0.1.1-to-0.1.2.diff.zip (diff from 0.1.1) | `fee17903b95679a7367cf5c37713e004f209647ae4e58113a5b90e8bcb0cf98f` | `CHK@2AQnFGmozmk5Q2bxYq6ORRcp7G~DW9hhPz4w0h3TrOw,S8e7SsWdKRk~AedDei3TUSxVYbz2zgTnH0LSD77beG8,AAMC--8/Freetalk-0.1.1-to-0.1.2.diff.zip` |

Tag `v0.1.2` (`8f931ac8`). Diff from 0.1.1: 8 files changed, 426 insertions(+), 4 deletions(-).

## 0.1.1 (2026-12-12)

Fixes for a node whose WoT database was emptied or restored: the garbage collection no longer deletes
the own identities and keeps the others for 3 days (#112), the log-in page waits for WoT and offers its
existing identities (#113), and the messages of authors which WoT does not know yet are no longer
hidden. The web interface keeps answering while Freetalk imports or deletes thousands of identities.
Change of behaviour: an own identity which was never used with Freetalk must be enabled once with "Use
with Freetalk". The database format stays 4, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1.1.jar (plugin) | `b1ed19e543d454e1d49c7e5ffe39a80a818cbc7886740ca67674e69b0479fe6d` | `CHK@LSjtCHVPPSp1Bg~MhJeTVyxHEWjAZEQpw1cfCS0MpVw,Xx0b31aYdFAsJn603MRWlM0Iu7n6Khp1hgTiPPnacRg,AAMC--8/Freetalk-0.1.1.jar` |
| Freetalk-0.1.1-src.zip (sources) | `fdc89471b2e31bda5ac5ec6e1d75899493766b4e033bf94354d77a4e4deb0e3a` | `CHK@uRBCaEfX-XpY0XjyEvNhkUn8z15SxaJ~yZpokJqevXk,eMCH6atoy5OE6JUvs7K1u7gDs2NNkkTkWxuZuii3vZQ,AAMC--8/Freetalk-0.1.1-src.zip` |
| Freetalk-0.1-to-0.1.1.diff.zip (diff from 0.1) | `4e7084cfea04417e9213ca3b69fb6e2d1f02a9e9b130fbf7fdb7b41ddc1692b6` | `CHK@F7k7ayNMj2NMgEevEmAjQBEKlHD5~aoJ8-5oAKDVCcg,iWsE~QEy29OVOr4lucZIlzNBt4pTN-AcxITya5zUslI,AAMC--8/Freetalk-0.1-to-0.1.1.diff.zip` |

Tag `v0.1.1` (`04ff18a5`). Diff from 0.1: 44 files changed, 4354 insertions(+), 290 deletions(-).

## 0.1 (2026-12-08)

First release which is not a release candidate. Fixes found while testing 0.1-RC8 on fred 1507 and
fred-ng (#99 to #102, #107, #108), introduction puzzles while WoT is busy (#79: #104, #106), and stored
fields which a later Java will not let db4o set (#6: #97, #98). The database format stays 4, as in
0.1-RC8, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1.jar (plugin) | `58326e42e45fcc46c6e2ad41cadcf8fcc0f5dd65777687f2e671cecb0458c5ff` | `CHK@AM4XeRKKEePsOJJFICvSHGGkz2oVF1wRl6zIbqh0qyI,HCv6wYBm~LFbfSEndFr6ayy2s6gdsdU-lOYUhn1j4Go,AAMC--8/Freetalk-0.1.jar` |
| Freetalk-0.1-src.zip (sources) | `d79025dadf737adfa65e5cc9faa87666d74f481ff043dbf80486722d43610ee0` | `CHK@aPk~dt-v2Vw1WpITq6aWjtq-gCiBhOJ3ugB42CSFS8c,I6LWNz7t-Jrb9ccab4LZd09LgPh3DWmxyG1RaFSWMwU,AAMC--8/Freetalk-0.1-src.zip` |
| Freetalk-0.1-RC8-to-0.1.diff.zip (diff from 0.1-RC8) | `a21608a841e6873fb0280e0e7e57154ae9fbb82287652fda89005096949f69a4` | `CHK@juTV0HBGu~sBGuzSac4O28v1saaqszmsySq72KoqdxM,ikLzqPzRrBWovBN-8SwT6SUfJL3c0xyhDloz2y8z9nE,AAMC--8/Freetalk-0.1-RC8-to-0.1.diff.zip` |

Tag `v0.1` (`dbf70244`). Diff from 0.1-RC8: 35 files changed, 960 insertions(+), 164 deletions(-).

## 0.1-RC8 (2026-12-08)

Eighth release candidate: Freetalk never waits for WoT, its requests are asynchronous (#78: #87 to #90,
#92, #93). Fewer permanent USK subscriptions (#82: #91), FCP server through fred's current plugin API
(#77: #86), message texts without leading tabs (#73: #74), wizard step parsing (#75: #84), and a
renamed database field (#76: #85). The database format changes from 3 to 4: 0.1-RC7 and older refuse
an upgraded database, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC8.jar (plugin) | `0b283a70d5f1110d9d4d70b98e3bb04d7c4485c4562bcafe02fb3be1304a6863` | `CHK@-5CxnoXzp9NHHvN~fRrnWToiXETaMDH2Hl-ObeDRU5s,PCmrl7kWWkFVYMdfaEksbmARyujABlxymOXiFpSJs~I,AAMC--8/Freetalk-0.1-RC8.jar` |
| Freetalk-0.1-RC8-src.zip (sources) | `aff4ac904a3f44cb50c7147fc19f9b36707ff583506f8135012d66059047321a` | `CHK@GkjiucJ9-8CHqkAIRvqrAXeRGDFG8lPN204nx2VRpPM,s5RPcmK7Dn-xhlIreVhPD1zxWasmz4lL4vAH-jcXUNE,AAMC--8/Freetalk-0.1-RC8-src.zip` |
| Freetalk-0.1-RC7-to-0.1-RC8.diff.zip (diff from 0.1-RC7) | `dac104aeb3493c71048421db9510a2e1052cb774fa6f0a1556cdaf4eea6f2cc6` | `CHK@0c054EM9T9q1Rt0ufE2Gq26rfx1~QGkpOLiORSYJMdQ,CXkoeq8hMIrjOa6Q6s1CV6GH2pc1h-sxzgaaFu~neF4,AAMC--8/Freetalk-0.1-RC7-to-0.1-RC8.diff.zip` |

Tag `v0.1-RC8` (`8e1f0882`). Diff from 0.1-RC7: 33 files changed, 3587 insertions(+), 986 deletions(-).

## 0.1-RC7 (2026-12-07)

Seventh release candidate: Freetalk stays usable while WoT is busy for a long time. It sends nothing to
WoT until WoT replied to a request which timed out, and its web interface waits at most 3 s for WoT
(#68: #69, #70), see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC7.jar (plugin) | `7123dbcd1321045afef9c4c8acc54022624d788ab0e052c94303a88bac46fdc9` | `CHK@BVmwD4TlrNy9FmCjSEe-yDlIsoIsvbNn5xPPnT6QnAA,fCkOtpO4lXveJInhw5jZ3FjMDn3ckj1U6g2fLesmB7k,AAMC--8/Freetalk-0.1-RC7.jar` |
| Freetalk-0.1-RC7-src.zip (sources) | `d0ac0d5bcc5c95d4f17b90d45dc24f5969f6d49d82817539674a75ce25fe9b70` | `CHK@Y8w5C0ZmmbkeaFRineUR8iBngpIEXTtOkLntIm61NFQ,Ae8QrjjzebHgbemk0RoYmoIyJfH5MGYzMJQxOjYR5pg,AAMC--8/Freetalk-0.1-RC7-src.zip` |
| Freetalk-0.1-RC6-to-0.1-RC7.diff.zip (diff from 0.1-RC6) | `4b1fcbf40aaca0c90aba586ad60491dd9169e7cf9721eb497a004989d4773ae1` | `CHK@pwc41oxAw4e0lNZBgdjqa8XYofOiLUmNdmnOCRREYSw,s2TzeR1yJoGDRQH9x8YWHuEHW-LsIQivPFIM5su6g9Q,AAMC--8/Freetalk-0.1-RC6-to-0.1-RC7.diff.zip` |

Tag `v0.1-RC7` (`786d6f64`). Diff from 0.1-RC6: 14 files changed, 400 insertions(+), 13 deletions(-).

## 0.1-RC6 (2026-12-07)

Sixth release candidate: Freetalk polls WoT every minute the way Sone does, and stays usable while WoT
is slow: no call to WoT while it holds its locks, cached trust counts, ratings sent in the background
(#49 to #52, #60 to #62), see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC6.jar (plugin) | `c344cce04bf86eee73a3d5f1e16b3e680c5176dbe7f7038067292274fe86f042` | `CHK@la9m0cltZh-rriYXFdyWu5-46jgpufZQj1leg8Ze~0Q,We0fu1r1SXwR8Kx7RysSupYEXZBwkfvtM3hpFLrZ4SI,AAMC--8/Freetalk-0.1-RC6.jar` |
| Freetalk-0.1-RC6-src.zip (sources) | `4205b6ce7fb23b20bedeb8e84535ec0a64af2becbd4a68b2d7fc02e41c55b17e` | `CHK@58BFdokK4nuGNJ1siMO8rTEyt59kTzZ5Frfm9WL0kOA,9ZZfJSet7nxJUoxu0ypxquV3at8XEtzvC5DJkzX14iI,AAMC--8/Freetalk-0.1-RC6-src.zip` |
| Freetalk-0.1-RC5-to-0.1-RC6.diff.zip (diff from 0.1-RC5) | `835c2403e6d6a5cf5c50efa67936a4aeb049ff3108203c1d53fdfd71177b96d0` | `CHK@ZheuTR9Ay~Aew0tUDeGtXdbJHBmxK1g7EcWoyVfh7bQ,i6azzkBk52cKBg64zjoBZhown2FrX5oRRdODVf4eVDY,AAMC--8/Freetalk-0.1-RC5-to-0.1-RC6.diff.zip` |

Tag `v0.1-RC6` (`695a0b10`). Diff from 0.1-RC5: 36 files changed, 3079 insertions(+), 545 deletions(-).

## 0.1-RC5 (2026-12-06)

Fifth release candidate: performance. Freetalk calls WoT much less often and not while holding its
database lock, writes much less to its database, and subscribes only to the message lists of the
identities whose messages are wanted (#34 to #38), see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC5.jar (plugin) | `fb21fcca1872140afa12b770ccbd91723ff2cc19994477ebe389235a986c154e` | `CHK@aZYmWxptEkG1KPZAztuw1vK5o8mcEBQYgdhNVR3814E,1iISfsSIRwbHVhD9m~s4ooGqskPRuCsITOOvUE2CF8Q,AAMC--8/Freetalk-0.1-RC5.jar` |
| Freetalk-0.1-RC5-src.zip (sources) | `09aa8785c847a90d20cd01b416d19ac592331edad7f1f122dfca9dffefe4cafd` | `CHK@n18qygzNboKraG0g5ozr6TBJEvcRVoq6mOkFB3~KT~o,ZhoNdF9jIGlr7ofiNAAufraCS0Ckc00IdfyqELIEDHY,AAMC--8/Freetalk-0.1-RC5-src.zip` |
| Freetalk-0.1-RC4-to-0.1-RC5.diff.zip (diff from 0.1-RC4) | `f49de79ae9cb621ff1606ac3df8dc130ceff9a5b7764c7a840e9cb51a6220c51` | `CHK@NNmZn2OJ7xawphZ8zs71KtvaH06~EHdtdDatZ48a2Zo,eoePxqKZtHp7FUTmamCSM1GJNjyxYnazFWyEXgpmMjc,AAMC--8/Freetalk-0.1-RC4-to-0.1-RC5.diff.zip` |

Tag `v0.1-RC5` (`d3749e51`). Diff from 0.1-RC4: 13 files changed, 805 insertions(+), 157 deletions(-).

## 0.1-RC4 (2026-12-06)

Fourth release candidate: Freetalk uses its own copy of db4o instead of the one of the node, which fixes
the startup race with Freereader (#5). Existing databases open unchanged, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC4.jar (plugin) | `b7ce902a4ed9151af443178abdd13b09fd2b8c54b013e93176f37dee857d653e` | `CHK@JX3uuYfQknDX3hYcRrm4CwFJoh~avtyUbtwOqjY2XEE,j-FoVnXuEVY3VKIEuA-Kq8O1uO3VZhmjgEhj6MkYyzM,AAMC--8/Freetalk-0.1-RC4.jar` |
| Freetalk-0.1-RC4-src.zip (sources) | `9ac72da02b868edafce7f0839028082a96800b6878983fd018ecb628562fe087` | `CHK@kHr83~9OAZVYYjd3cV3hI83lZs79LLmCJECnQlkLC3Q,4r-20NSL1~ZZIC-l3SeVAQIZI0KEpRewuJH1hLCdNKA,AAMC--8/Freetalk-0.1-RC4-src.zip` |
| Freetalk-0.1-RC3-to-0.1-RC4.diff.zip (diff from 0.1-RC3) | `161a38d02ff7f0c7b0335cb97a84fbf114a99ef4ebb6f9cd162a52c7753af2cf` | `CHK@FTxuIJogq0v0VldFG4wv4jJUUSsjb53qLtT3L3vwQY0,YRMWy3gSynmDzbu8VHrTeqSvobBURPjhJzuW2vm8--A,AAMC--8/Freetalk-0.1-RC3-to-0.1-RC4.diff.zip` |

Tag `v0.1-RC4` (`f991e864`). Diff from 0.1-RC3: 22 files changed, 239 insertions(+), 71 deletions(-).

## 0.1-RC3 (2026-12-02)

Third release candidate: the fixes of the bugs found while testing 0.1-RC1, in FCP, in the web
interface and in the NNTP server. Two changes are visible to FCP clients, see CHANGELOG.md.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC3.jar (plugin) | `a28a3e136cb9de9d3eed414c0f48d468b2c5a7b29016bfc2c4b147aeb82094db` | `CHK@3c6uT16osrGS9WTZ9fxwAAZjckT9gw9qJvE9hPbT7UM,ay6KKuHIlJyWentLutAm9gqEZZoH~Y4CIrolX5XYm~g,AAMC--8/Freetalk-0.1-RC3.jar` |
| Freetalk-0.1-RC3-src.zip (sources) | `248e0c7334cbacbce3a333793e0fa8691a91382a07419bfcd6bedac2cea08a05` | `CHK@veJrLqlRzd3ZZUWXHOYuYLbWyzZbAWmha626mlxq9NY,y2rKDkwsprXLI0H~~xQdxmz251WAASqraQQ6nT6kyFk,AAMC--8/Freetalk-0.1-RC3-src.zip` |
| Freetalk-0.1-RC2-to-0.1-RC3.diff.zip (diff from 0.1-RC2) | `8a19100633025d9b4402aab78433bdf702ad0bf6595a513db021fc20d2f2672c` | `CHK@iCGnqeuG82VMSynuXkomYpirnFPJ~SLtDedpHNtooCY,rBzjQYlggOETpbQH8L~9Kt0pmiUVnliEz60RuXhgLeM,AAMC--8/Freetalk-0.1-RC2-to-0.1-RC3.diff.zip` |

Tag `v0.1-RC3` (`33571287`). Diff from 0.1-RC2: 23 files changed, 1075 insertions(+), 24 deletions(-).

## 0.1-RC2 (2026-12-02)

Second release candidate: no change to the code of the plugin since 0.1-RC1. The Gradle build
initializes the db4o submodule itself. Tagged on the branch `release-0.1-RC2`.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC2.jar (plugin) | `37eb210258d515932cefda2515a20b18f9089d341e7ee676e609ca8115d70a08` | `CHK@cITFH7E-Hk0M4M-NPfL4R-MbyenZw3zltwrvQ-XIsRk,3Q8y0xpkPDKWqphQTA11NG5PWQ83v-0QD0E6mxYqXz0,AAMC--8/Freetalk-0.1-RC2.jar` |
| Freetalk-0.1-RC2-src.zip (sources) | `cb1e7bdb0d8cd5016c5a370d9703dfc9fd15fe5f8cf5bc508e3766c29033238c` | `CHK@hPT1faDuUip62E7VYk4FkPhzH2wZ-blr1FYV8aEzwxE,oryuNZgo2wT5yRRDbJ4W8fvF4L0I5Xneek~568j9x0E,AAMC--8/Freetalk-0.1-RC2-src.zip` |
| Freetalk-0.1-RC1-to-0.1-RC2.diff.zip (diff from 0.1-RC1) | `620b804220b2b18c2fa9120f41b0ea5fb7b5e3872fd728d4ff692e129a4d5fa5` | `CHK@znOTSybJcnfs6pG0c7wkxIGy4EO6QD-qXLsY4kRtHp4,JlQdwP-2~YbTKNAGrqmZPqHVM91J17wfwRduvo06MEY,AAMC--8/Freetalk-0.1-RC1-to-0.1-RC2.diff.zip` |

Tag `v0.1-RC2` (`664dcf6a`). Diff from 0.1-RC1: 5 files changed, 23 insertions(+), 6 deletions(-).

## 0.1-RC1 (2026-12-02)

First release candidate of this fork: the official build0013 with the fixes needed to run on fred build
1507 (the hyphanet `next` branch) with the current Web of Trust, by changing only Freetalk.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC1.jar (plugin) | `6ea01cdb2d820505ae9bc140d3986abfa911f4d460a7228c19dabf3fd585edfe` | `CHK@~yT~LsM0-0YQXtkPch-qHKJ8pabz8QIawopuiITRKRU,F1P73Q3i-t~aBmh2ZKrJ1KcOr6clzHcCht2xUso09-E,AAMC--8/Freetalk-0.1-RC1.jar` |
| Freetalk-0.1-RC1-src.zip (sources) | `cb04ac5ff25a5ddcefbb4dcaaad80fd26530a53e8ecac1bf2eeda069ae4dc380` | `CHK@HfT55wSCrNtjss7LzNjL0-aoBCEdep-XA42RF1VL8Ck,wphxjiE-5toEVYaO0b30UDBIunjg9loXzUUh4OeaELI,AAMC--8/Freetalk-0.1-RC1-src.zip` |
| Freetalk-build0013-to-0.1-RC1.diff.zip (diff from build0013) | `c37d2cd4faaeb7130c6cb2acee974560cd2a5c7fc7711acbc3abd6f9dfe80da7` | `CHK@nbgXd4eMrY~cZFOO95a~L4sGSF~Q~HF79Ag5oSgIkDE,6DftC-0ri5N5hLC-k-nXyPp~qh1hBwNulXyCyi8cIKM,AAMC--8/Freetalk-build0013-to-0.1-RC1.diff.zip` |

Tag `v0.1-RC1` (`96669d40`). Diff from build0013: 101 files changed, 3250 insertions(+), 893 deletions(-).
