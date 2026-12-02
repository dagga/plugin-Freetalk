# Releases

Files of each release of this fork, published on Hyphanet. Load the plugin JAR from the Plugins page of
your node ("Load a plugin from Freenet") with its key. The changes are listed in CHANGELOG.md. The source
archives are for reading and comparing. To build a release, use a git clone of its tag: the Gradle build
needs git.

## 0.1-RC1 (2026-12-02)

First release candidate of this fork: the official build0013 with the fixes needed to run on fred build
1507 (the hyphanet `next` branch) with the current Web of Trust, by changing only Freetalk.

| File | SHA-256 | Hyphanet |
|---|---|---|
| Freetalk-0.1-RC1.jar (plugin) | `6ea01cdb2d820505ae9bc140d3986abfa911f4d460a7228c19dabf3fd585edfe` | `CHK@~yT~LsM0-0YQXtkPch-qHKJ8pabz8QIawopuiITRKRU,F1P73Q3i-t~aBmh2ZKrJ1KcOr6clzHcCht2xUso09-E,AAMC--8/Freetalk-0.1-RC1.jar` |
| Freetalk-0.1-RC1-src.zip (sources) | `cb04ac5ff25a5ddcefbb4dcaaad80fd26530a53e8ecac1bf2eeda069ae4dc380` | `CHK@HfT55wSCrNtjss7LzNjL0-aoBCEdep-XA42RF1VL8Ck,wphxjiE-5toEVYaO0b30UDBIunjg9loXzUUh4OeaELI,AAMC--8/Freetalk-0.1-RC1-src.zip` |
| Freetalk-build0013-to-0.1-RC1.diff.zip (diff from build0013) | `c37d2cd4faaeb7130c6cb2acee974560cd2a5c7fc7711acbc3abd6f9dfe80da7` | `CHK@nbgXd4eMrY~cZFOO95a~L4sGSF~Q~HF79Ag5oSgIkDE,6DftC-0ri5N5hLC-k-nXyPp~qh1hBwNulXyCyi8cIKM,AAMC--8/Freetalk-build0013-to-0.1-RC1.diff.zip` |

Tag `v0.1-RC1` (`96669d40`). Diff from build0013: 101 files changed, 3250 insertions(+), 893 deletions(-).
