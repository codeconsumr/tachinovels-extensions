# TachiNovels extensions

Sources for [TachiNovels](https://github.com/codeconsumr/TachiNovels), packaged as small APKs the way Mihon's extensions are. The app finds them on the phone, loads their code, and lists their sources in Browse. Every source here is legal: public domain, open access, or the site's own free API.

| Extension | What it serves |
|---|---|
| Standard Ebooks | Proofread public domain EPUBs with covers |
| Europe PMC | Open-access biomedical and life-science papers, full text reflowed for reading |
| OpenAlex | Open-access papers and books in every field, as PDFs. Each open copy (publisher, repository, preprint) is listed, so a site that blocks apps has fallbacks |
| OpenStax | Free peer-reviewed textbooks (maths, science, business, humanities; some in Spanish), each section a chapter with its figures and equations |
| Open Textbook Library | About 2,000 openly licensed textbooks collected by the University of Minnesota, most reviewed by faculty. Only books with a downloadable PDF or EPUB, each file a chapter |

## Using it

In TachiNovels, open **Browse › Extensions**. This repo is there by default (`https://raw.githubusercontent.com/codeconsumr/tachinovels-extensions/repo`). Tap **Install**, and Android asks you to confirm. Adding the repo trusts the key its extensions are signed with; an extension signed by any other key shows as untrusted until you trust it.

An extension that has the same source as one built into the app replaces the built-in one, so a fix can ship here without a new app.

## Layout

- `src/<lang>/<name>/` is one extension: `build.gradle` names it, `src/` holds the code, `res/mipmap-xxxhdpi/ic_launcher.png` is its icon, `test/` its tests.
- `common.gradle` is the shared build. It sets the package (`app.tachinovels.extension.<lang>.<name>`), the version (`<lib>.<code>`, e.g. 1.0.3), and the manifest entries the app looks for.
- `lib/source-api/` is a copy of the app's source API. Extensions compile against it but don't ship it: at runtime they use the app's own copy, with its OkHttp, Jsoup, coroutines and Kotlin standard library. `tools/sync-source-api.sh` refreshes it.

## Adding an extension

1. Make `src/<lang>/<name>/build.gradle`:
   ```groovy
   ext {
       extName = 'My Source'
       extClass = '.MySource'      // a Source or a SourceFactory, relative to the package
       extVersionCode = 1          // bump on every change
       extSources = [[name: 'My Source', lang: 'en']]
   }
   apply from: "$rootDir/common.gradle"
   ```
2. Put the code under `src/app/tachinovels/extension/<lang>/<name>/`. Use that package, not the app's: the app's classes win over an extension's when the names clash.
3. Never change a source's name or language once it ships. The source id comes from them, and libraries lose their link if it changes.
4. Test: `./gradlew :<lang>-<name>:testDebugUnitTest` (live network tests run with `LIVE_TESTS=1`).

## Publishing

```
python tools/build_repo.py --publish
```

This builds every extension in release mode, writes `index.min.json`, `repo.json`, `apk/` and `icon/` into `./repo`, and pushes that to the `repo` branch.

Releases must be signed with the repo key. `signing.properties` (not committed) points to it:

```
storeFile=/path/to/extensions-signing.jks
storePassword=...
keyAlias=extensions
keyPassword=...
```

Keep a backup of the key and its password. If it's lost, a new key means uninstalling every extension and installing it again, because Android only updates an app with the key it was signed with.
