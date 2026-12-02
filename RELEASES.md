# Releases

Files of each release of this fork, published on Hyphanet. Load the plugin JAR from the Plugins page of
your node ("Load a plugin from Freenet") with its key. The changes are listed in CHANGELOG.md. The source
archives are for reading and comparing. To build a release, use a git clone of its tag: the Gradle build
needs git.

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
