# Architecture

Overview of how Mon is built: the modules and their dependencies, the layers, the presentation
pattern, and the main runtime flows. For the dictionary and pack system in depth, see
[dictionary-architecture.md](dictionary-architecture.md); for build commands and gotchas, see
`AGENTS.md`. The module edges below come from the `build.gradle.kts` files; where this document and
the build scripts disagree, trust the scripts.

Mon is a reading/learning app. It shows readings with furigana and dictionary lookups, using a
Japanese tokenizer. It is a Kotlin Multiplatform project (Android, desktop, iOS) with Compose
Multiplatform UI, Room for persistence and Koin for dependency injection. A Python server
(`server/`, see [its README](../server/README.md) and the [ADRs](adr/README.md)) tokenizes for
clients without a local tokenizer; section 9 shows how the app uses it.

## Principles

- **Layered, one direction.** `:shared` depends on features and core modules; features depend on
  lower layers; nothing depends upward.
- **Capabilities, not implementations.** Code above `:core:tokenizer` and `:core:dictionary` asks a
  provider (`TokenizerProvider`, `DictionaryProvider`) and never assumes where a tokenizer or a
  dictionary comes from: an installed pack or Mon's server.
- **Downloadable packs.** Dictionaries and the Sudachi tokenizer dictionary are packs installed
  from a hosted catalog. The app works without any pack; Japanese readings are then stored
  *pending* (without tokens) and tokenized once a pack arrives.
- **Unidirectional presentation.** State flows down, intents flow up, one-off effects go through a
  channel.
- **Features are isolated.** A feature depends on neither `:core:database` nor another feature nor
  `:core:navigation`; `mon.feature` fails configuration if it does. `:shared` wires them together.

## 1. Modules

```mermaid
flowchart TB
  subgraph Platforms
    androidApp[":androidApp"]
    desktopApp[":desktopApp"]
    iosApp["iosApp (Xcode)"]
  end

  shared[":shared<br/>App(), MonNavHost, initKoin"]

  subgraph Features
    library[":feature:library"]
    addreading[":feature:addreading"]
    dictionaries[":feature:dictionaries"]
    reader[":feature:reader"]
    vocabulary[":feature:vocabulary"]
    review[":feature:review"]
    accountF[":feature:account"]
  end

  subgraph Core
    nav[":core:navigation"]
    arch[":core:arch"]
    ui[":core:ui"]
    ds[":core:designsystem"]
    domain[":core:domain"]
    data[":core:data"]
    db[":core:database"]
    tok[":core:tokenizer"]
    dict[":core:dictionary"]
    packs[":core:packs"]
    net[":core:network"]
    account[":core:account"]
    sync[":core:sync"]
    model[":core:model"]
  end

  conv[":tools:pack-converter<br/>(command-line, not in the app)"]

  androidApp --> shared
  desktopApp --> shared
  iosApp --> shared

  shared --> library & addreading & dictionaries & review & accountF
  shared --> nav & ui & domain & data & db & tok & dict & packs & net & account & sync & ds

  library --> data & ds
  addreading --> domain & data & tok & ds
  dictionaries --> packs & ds
  review --> domain & data & ui & ds
  accountF --> sync & account & data & ds

  domain --> data & tok & dict & model
  data --> db & model
  account --> net
  sync --> account & data & net
  tok --> packs & net & model
  dict --> packs & model
  packs --> model
  ui --> ds
```

Every feature and the `:core:ui` module also use `:core:arch` and `:core:model` through the
convention plugins. Platform entry points only embed `:shared`.

| Module | Responsibility |
| --- | --- |
| `:shared` | The single `App()` composable, `MonNavHost`, the Koin bootstrap `initKoin`, Compose resources. |
| `:core:model` | Data models: `Reading`, `ReadingSummary`, `MonToken`, `Language`, `DictionaryEntry`, ... |
| `:core:domain` | Use cases: `AddReadingUseCase`, `TokenizePendingReadingsUseCase`, `LookupWordUseCase`, the saved-word use cases (`SaveWordUseCase`, `RemoveSavedWordUseCase`, `RestoreSavedWordUseCase`, `SetSavedWordNoteUseCase`), and `PendingTokenization`. |
| `:core:data` | Repositories (`ReadingRepository`, `VocabularyRepository`, `UserRepository`); maps between Room entities and models. |
| `:core:database` | Room `MonDatabase`, DAOs, schemas and migrations (KSP codegen). |
| `:core:tokenizer` | `Tokenizer`, `TokenizerProvider`, the Sudachi pack (`SudachiFormat`, `SudachiReader`), the server's tokenizers (`RemoteTokenizerProvider`, `RemoteTokenizer`) and `CompositeTokenizerProvider`, which asks the pack first. |
| `:core:network` | `MonApi`, the client of Mon's server, on Ktor; its models are generated from `contract/openapi.json`. |
| `:core:account` | `AccountManager`: the session with Mon's server (sign-in, token refresh) and where it is kept (Android Keystore, a user-only file on the desktop). |
| `:core:sync` | `SyncEngine` (push and pull, ADR 10), `SyncScheduler` (WorkManager on Android, a coroutine loop on the desktop) and `AccountSync` (sign-in and sign-out with what they do to local data). See [sync.md](sync.md). |
| `:core:dictionary` | `MonDictionary`, `DictionaryProvider`, the JMdict reader and `jmdict-sqlite` format. |
| `:core:packs` | The generic pack system: catalog, download, install, remove. Knows no file format. |
| `:core:ui` | Reusable content-aware Compose UI: `TokenizedText`, the look-up sheet, and the vocabulary pieces (`VocabWordCard`, `SentenceWithWord`, `JlptLevelChip`, `SheetNoteField`). Has no resources of its own. |
| `:core:designsystem` | Theme, components, modifiers, generated icon catalog. No domain models. |
| `:core:navigation` | Navigation 3 keys (`MonNavKey`) and `MonNavConfiguration`. |
| `:core:arch` | `BaseViewModel<State, Intent, Effect>`. |
| `:feature:*` | Screens: library, add reading, dictionaries (pack management), reader (text with furigana and the word look-up sheet), vocabulary (saved words, all or per reading), review (FSRS review of the saved words), account (sign-in and sync status). |
| `:tools:pack-converter` | Turns dictionary source files into packs and writes the catalog. |

## 2. Layers and rules

```mermaid
flowchart TB
  UI["UI: screens (stateless) + design system"]
  VM["Presentation: ViewModels (State / Intent / Effect)"]
  UC["Domain: use cases"]
  REPO["Data: repositories"]
  CAP["Capabilities: TokenizerProvider, DictionaryProvider, PackManager"]
  STORE["Storage: Room, installed pack files"]

  UI --> VM
  VM --> UC
  VM -. "simple reads only" .-> REPO
  UC --> REPO
  UC --> CAP
  REPO --> STORE
  CAP --> STORE
```

- A feature may read through a repository directly for a simple query (the library list uses
  `ReadingRepository.observeReadingSummaries()`). Writes, and logic that combines repositories or
  the tokenizer, go through a use case.
- Screens and view models never touch `:core:database` or `:core:tokenizer` implementations.
- Lists use light summary models (`ReadingSummary`); the full `Reading` with tokens is loaded only
  for one reading (`getReading`).

## 3. Class diagram

Core types and their relationships. Implementations marked `internal` are not visible outside their
module.

```mermaid
classDiagram
  direction LR

  %% Presentation
  class BaseViewModel~State, Intent, Effect~ {
    <<abstract>>
    +state: StateFlow~State~
    +effects: Flow~Effect~
    #sendEffect(effect)
  }

  %% Domain
  class AddReadingUseCase
  class TokenizePendingReadingsUseCase
  class PendingTokenization {
    +request()
  }
  class LookupWordUseCase {
    +lookup(token) LookupResult
  }

  %% Data
  class ReadingRepository {
    <<interface>>
    +observeReadingSummaries()
    +getReading(id)
    +saveAnalysis()
  }
  class RoomReadingRepository
  class MonDatabase

  %% Tokenizer
  class Tokenizer {
    <<interface>>
    +language
    +id
    +tokenize(text) List~MonToken~
  }
  class TokenizerProvider {
    <<interface>>
    +tokenizerFor(language) Tokenizer?
    +changes: Flow~Unit~
  }
  class PackTokenizerProvider {
    <<internal>>
  }
  class CompositeTokenizerProvider {
    <<internal>>
  }
  class RemoteTokenizerProvider {
    <<internal>>
  }
  class RemoteTokenizer {
    <<internal>>
  }
  class MonApi
  class SudachiReader {
    <<internal>>
  }
  class SudachiFormat

  %% Dictionary
  class MonDictionary {
    <<interface>>
    +lookup(query) List~DictionaryEntry~
  }
  class DictionaryProvider {
    <<interface>>
    +dictionariesFor(source, gloss) List~MonDictionary~
  }
  class PackDictionaryProvider {
    <<internal>>
  }
  class JmdictDictionary {
    <<internal>>
  }
  class JmdictFormat

  %% Packs
  class PackManager {
    <<interface>>
    +packs: StateFlow~List~Pack~~
    +readers() List~PackReader~
    +refreshCatalog() CatalogError?
  }
  class FilePackManager
  class PackInstaller
  class PackFormat {
    <<interface>>
    +open(pack) PackReader
    +verify(file)
  }
  class PackReader {
    <<interface>>
    +pack: CatalogPack
  }
  class CloseableReader {
    <<interface>>
  }

  BaseViewModel ..> AddReadingUseCase : feature VMs call
  BaseViewModel ..> ReadingRepository : simple reads

  AddReadingUseCase --> ReadingRepository
  AddReadingUseCase --> TokenizerProvider
  AddReadingUseCase ..> PendingTokenization : request()
  TokenizePendingReadingsUseCase --> ReadingRepository
  TokenizePendingReadingsUseCase --> TokenizerProvider
  PendingTokenization --> TokenizePendingReadingsUseCase
  PendingTokenization ..> TokenizerProvider : collects changes
  LookupWordUseCase --> DictionaryProvider

  ReadingRepository <|.. RoomReadingRepository
  RoomReadingRepository --> MonDatabase

  TokenizerProvider <|.. CompositeTokenizerProvider
  CompositeTokenizerProvider --> PackTokenizerProvider : first
  CompositeTokenizerProvider --> RemoteTokenizerProvider : otherwise
  TokenizerProvider <|.. PackTokenizerProvider
  PackTokenizerProvider --> PackManager
  TokenizerProvider <|.. RemoteTokenizerProvider
  RemoteTokenizerProvider --> MonApi
  Tokenizer <|.. RemoteTokenizer
  RemoteTokenizer --> MonApi
  Tokenizer <|.. SudachiReader
  CloseableReader <|.. SudachiReader
  PackFormat <|.. SudachiFormat
  SudachiFormat ..> SudachiReader : opens

  DictionaryProvider <|.. PackDictionaryProvider
  PackDictionaryProvider --> PackManager
  MonDictionary <|.. JmdictDictionary
  CloseableReader <|.. JmdictDictionary
  PackFormat <|.. JmdictFormat
  JmdictFormat ..> JmdictDictionary : opens

  PackReader <|-- CloseableReader
  PackManager <|.. FilePackManager
  FilePackManager --> PackInstaller
  FilePackManager --> PackFormat : getAll registered
  PackManager ..> PackReader : readers()
```

Notes on the diagram:

- `Tokenizer` and `MonDictionary` are **capabilities**: interfaces that a reader implements *next
  to* `PackReader`; they do not extend it, so an online dictionary could implement
  `MonDictionary` too.
- A module that owns a format only registers it in Koin
  (`single { JmdictFormat } bind PackFormat::class`); `FilePackManager` collects every `PackFormat`
  with `getAll<PackFormat>()`, so the manager never changes for a new format.
- `PackTokenizerProvider` and `PackDictionaryProvider` retry a call when a reader was closed by an
  update or removal (`PackClosedException`), and throw `TokenizerUnavailableException` /
  `DictionaryUnavailableException` if the pack is gone.

## 4. Presentation and navigation

Each feature has a `*Contract.kt` (state, sealed intents, effects), a view model extending
`BaseViewModel`, and a stateless `Screen(state, onIntent)`.

```mermaid
sequenceDiagram
  participant S as Screen (stateless)
  participant VM as ViewModel
  participant UC as Use case / repository
  participant N as MonNavHost (:shared)

  S->>VM: onIntent(Intent)
  VM->>UC: call
  UC-->>VM: result
  VM-->>S: state (StateFlow)
  VM-->>N: effects (e.g. OpenReader), delivered once
  N->>N: map effect to MonNavKey, push on back stack
```

- Intents are UI input, state is what is rendered, effects are one-off events. Effects are never
  signalled through state; a screen without effects uses `NoEffect`.
- View models expose typed errors (for example `LibraryError`), never exception messages; the
  screen maps them to string resources.
- Features do not depend on `:core:navigation`. `MonNavHost` collects their effects and maps them
  to `MonNavKey`s (`Library`, `AddReading`, `Dictionaries`, `Reader`). A new key must be registered
  in `MonNavConfiguration`, or back-stack restore crashes.
- Each bottom-bar tab (`Library`, `Vocabulary`, `Dictionaries`) has its own back stack, owned by
  `MonAppNavigator`. The bottom bar is rendered by `MonNavHost` on every screen, with the shown tab
  selected. It hides while the on-screen keyboard is open (`isKeyboardOpen()` in
  `:core:designsystem`).
- Strings live in each feature's `composeResources`; do not hardcode UI strings. A count uses a
  `<plurals>` resource with `pluralStringResource` ("1 word", "2 words"), not a fixed plural.
  `:core:ui` and `:core:designsystem` have no resources: the feature passes them the strings they
  need as parameters (`VocabWordCard(noteMarker = …)`, `LookupBottomSheet(strings = …)`).

### Leaving the Import screen

`MonNavHost` coordinates the Import screen with the rest of the app, so the feature stays free of
navigation. The screen reports whether it holds text (`importHasText`). While it does, a tab tap is
turned into `AddReadingIntent.Close` (through the `importCloseRequests` flow), which shows the
discard dialog instead of dropping the text. A successful import removes `AddReading` from the back
stack before the Reader opens, so back from the Reader goes to Library.

```mermaid
sequenceDiagram
  actor User
  participant Bar as BottomNavBar
  participant Host as MonNavHost (:shared)
  participant Screen as AddReadingScreen
  participant VM as AddReadingViewModel
  participant Nav as MonAppNavigator

  rect rgb(240,240,240)
  Note over User,Nav: Tab tap while the screen holds text
  User->>Bar: tap tab
  Bar->>Host: onTabSelected
  Host->>VM: importCloseRequests, Close
  VM-->>Screen: showDiscardDialog = true
  alt Discard
    User->>Screen: confirm
    Screen->>VM: DiscardConfirmed
    VM-->>Host: effect Closed
    Host->>Nav: close(AddReading)
  else Keep editing
    Screen->>VM: DiscardDismissed
  end
  end

  rect rgb(240,240,240)
  Note over User,Nav: Successful import
  User->>Screen: Import
  Screen->>VM: Import
  VM-->>Host: effect Imported(readingId)
  Host->>Nav: close(AddReading)
  Host->>Nav: navigateTo(Reader(readingId))
  end
```

## 5. Runtime flows

### Adding a reading

```mermaid
sequenceDiagram
  participant VM as AddReading ViewModel
  participant UC as AddReadingUseCase
  participant TP as TokenizerProvider
  participant R as ReadingRepository
  participant PT as PendingTokenization

  VM->>UC: add(text, language)
  UC->>UC: validate input
  UC->>TP: tokenizerFor(language)
  alt tokenizer available and succeeds
    TP-->>UC: Tokenizer
    UC->>R: save reading with tokens (tokenizedWith = tokenizer.id)
  else none, unavailable, or fails
    UC->>R: save reading without tokens (pending)
    UC->>PT: request()
  end
```

### Importing a text file

The Import screen (`:feature:addreading`) fills its text area from a `.txt` file. Common code only
sees a `PickedFile` (name, size, and a `readBytes` that moves to a background dispatcher itself).
The system picker (Android and desktop) and the drop target (desktop only) are `expect`/`actual`
code in `file/`; the checks and decoding in `TextFileDecoder.kt` are plain Kotlin. A file must end
in `.txt` and be at most 2 MB. Only UTF-8 is read (a BOM is skipped, CRLF becomes LF); any other
encoding is reported as unreadable rather than shown as garbage. A file replaces the text, and its
name fills the title only when the title is blank. The screen is locked while a file is read.

```mermaid
sequenceDiagram
  actor User
  participant Screen as AddReadingScreen
  participant Picker as TextFilePicker (expect/actual)
  participant VM as AddReadingViewModel
  participant Dec as TextFileDecoder (common)

  User->>Screen: Add file (or drop a file, desktop only)
  Screen->>Picker: open picker
  Picker-->>Screen: PickedFile(name, size, readBytes)
  Screen->>VM: FileChosen(file)
  VM->>Dec: checkBeforeReading(name, size)
  alt not .txt, or over 2 MB
    Dec-->>VM: FileNotText / FileTooLarge
    VM-->>Screen: state.error
  else may be read
    VM->>VM: readingFileName = name (screen locked)
    VM->>Picker: file.readBytes()
    Picker-->>VM: bytes
    VM->>Dec: decodeTextFile(name, bytes)
    alt valid UTF-8, not blank
      Dec-->>VM: Text(title, text)
      VM-->>Screen: text replaced, title filled only if blank
    else
      Dec-->>VM: Rejected(FileUnreadable / FileEmpty / FileTooLarge)
      VM-->>Screen: state.error
    end
  end
```

The platform split:

```mermaid
flowchart LR
  subgraph common["commonMain (:feature:addreading)"]
    VM[AddReadingViewModel]
    Screen[AddReadingScreen]
    PF["PickedFile<br/>name, size, readBytes"]
    Dec["TextFileDecoder<br/>checkBeforeReading, decodeTextFile"]
    Exp["expect: rememberTextFilePicker<br/>supportsFileDrop, textFileDropTarget"]
  end
  Android["androidMain<br/>system picker"]
  Jvm["jvmMain<br/>picker and file drop"]

  Screen --> Exp
  Exp -. actual .-> Android
  Exp -. actual .-> Jvm
  Exp --> PF
  VM --> PF
  VM --> Dec
```

### Tokenizing pending readings

`PendingTokenization` runs `TokenizePendingReadingsUseCase` once at start (from `initKoin`) and
again on every `TokenizerProvider.changes` emission, one run at a time. `saveAnalysis` only writes
to a reading that is still pending, so tokenizing the same reading twice is harmless.

```mermaid
sequenceDiagram
  participant PM as PackManager
  participant TP as TokenizerProvider
  participant PT as PendingTokenization
  participant UC as TokenizePendingReadingsUseCase
  participant R as ReadingRepository

  PM-->>TP: installed packs changed
  TP-->>PT: changes emits
  PT->>UC: run (serialized)
  UC->>R: pending readings
  UC->>TP: tokenizerFor(language)
  UC->>R: saveAnalysis (pending readings only)
```

### Looking up a word

`LookupWordUseCase` looks a `MonToken` up in every dictionary `DictionaryProvider` offers for the
language pair and returns `LookupResult`: `Found`, `NotFound`, `NoDictionaryInstalled` (which the
UI turns into a "get a dictionary" prompt) or `Unavailable` (a dictionary could not answer right
now, so "not found" would be a claim the app can't make; the sheet offers a retry).

The Reader (`:feature:reader`) calls it. `ReaderViewModel` observes the reading with
`ReadingRepository.observeReading`, so a reading stored without tokens shows its plain text and
switches to tokens (with furigana) when `PendingTokenization` saves the analysis. A tap on a word
cancels any running lookup, shows the sheet in its loading state, and maps the `LookupResult` to a
`LookupUiState`; only the lookup for the latest tap can change the sheet. Opening a reading is
recorded by the Library, which starts the Reader, not by the Reader.

### Saving a word

The look-up sheet of the Reader can save the tapped word. `ReaderViewModel` keeps the entries of the
latest lookup and saves the first one shown, so the saved entry is the one the user saw.

```mermaid
sequenceDiagram
  participant S as Look-up sheet
  participant R as ReaderViewModel
  participant UC as SaveWordUseCase
  participant V as VocabularyRepository
  participant DB as Room (saved_word)

  S->>R: ToggleSave
  R->>UC: execute(readingId, tokenIndex, entry)
  UC->>UC: sentenceAround(tokens, index), vocabularyForm()
  UC->>V: save(NewSavedWord)
  V->>DB: saveIfAbsent (unique readingId + dictionaryForm)
  DB-->>R: observeForReading emits, the highlights and the sheet update
```

- **A snapshot, not a link.** A saved word stores its dictionary form, surface, kana, first gloss,
  JMdict entry number and the sentence it came from (the sentence text, the word's offsets in it,
  and the sentence's offset in the reading). It shows without any dictionary pack. Nothing
  re-reads the dictionary later. The JLPT level is always null for now because the dictionaries
  carry none.
- **One word per form per reading.** The key is `vocabularyForm()`: the token's dictionary form,
  or its surface when the tokenizer gave none. `saved_word` has a unique index on
  `(readingId, dictionaryForm)`, and saving again returns the existing word. The Reader
  highlights every token whose form is saved, so a saved word is marked everywhere it occurs.
- **Deleted with the reading** (`ON DELETE CASCADE`).
- **Unsaving stays possible without a dictionary.** The sheet shows the toggle and the note when
  the lookup found an entry *or* the word is already saved (`ReaderSelection.canSave`).
- **Remove and Undo.** `RemoveSavedWordUseCase` returns the removed word; the Reader sends a
  `ShowRemoved` effect with it, and Undo calls `RestoreSavedWordUseCase`, which puts back the same
  id, note and time. The typed note is stored before the word is removed, so Undo keeps it.
- **Notes.** A blank note means no note, and a note is cut to `MAX_NOTE_LENGTH`. The Reader keeps
  the typed text as a draft and stores it when the field loses focus, when another word is tapped
  and when the sheet closes.
- **Reading the words.** The Vocabulary screens (`:feature:vocabulary`) read through
  `VocabularyRepository` (`observeGroups()` for the tab, `observeForReading` for one reading) and
  filter in memory (`VocabularyFilter.kt`).

### Opening a saved word in its reading

The Vocabulary screens open a saved word's sheet; "Show in reading" navigates to
`Reader(readingId, focusWordId)`. The Reader resolves the word's token from the sentence offsets
(`tokenIndexAtOffset`), scrolls to it and outlines it until the user scrolls or taps. The key
`ReadingVocabulary(readingId)` (one reading's words) is pushed from the Reader and from a group's
"See all" in the tab; `MonAppNavigator.navigateTo` goes back to a key already in the stack instead
of pushing it again, so Reader and list do not pile up in a loop.

### Installing a pack

```mermaid
sequenceDiagram
  participant UI as Dictionaries screen
  participant PM as FilePackManager
  participant I as PackInstaller
  participant F as PackFormat

  UI->>PM: download(pack)
  PM->>I: install (runs in the manager's own scope)
  I->>I: https only, free space, download, sha256, gunzip
  I->>F: verify(file)
  I->>I: commit (pack.json written last)
  PM->>PM: close old reader, update packs StateFlow
```

## 6. Persistence and data

- **Room** (`MonDatabase`) stores readings and their tokens, the saved words (`saved_word`, one
  row per word per reading), the review logs (`review_log`) and the sync state (`sync_state`).
  Synced rows carry `updatedAt`, `deletedAt` (a delete leaves a tombstone until sync has passed it
  on), `syncVersion` and `dirty`; queries hide tombstones, and a saved word shows only while its
  reading is there (no foreign keys between synced tables, see [sync.md](sync.md)). A reading records the id of the
  tokenizer that produced its tokens (`tokenizedWith`); `null` means pending. Schemas are exported
  to `core/database/schemas/`. Before the first release a schema change edits version 1 in place
  (no migrations); after it, every schema change bumps the version and needs a `Migration`,
  covered by a test.
- **Pack files** live in `<base>/<packId>/pack.dat` plus `pack.json`. The base is
  `noBackupFilesDir/dictionaries` on Android and `~/.mon/dictionaries` on desktop. The folder name
  is historical and must not change.
- **Catalog**: the app reads the `catalog.json` of the latest release of `mon-data` and offers only
  packs whose format, schema and languages it supports.

## 7. Dependency injection

Koin. Each module registers its own Koin module, and all of them are listed in `:shared`
(`Koin.kt`, `initKoin`); a new module must be added there. Platform differences are limited to
`expect`/`actual` Koin modules (`packsModule`, the Sudachi format registration, the HTTP engine of
`networkModule`) and the `jvmAndAndroidMain` source set that holds the file, Ktor and SQLite code.

## 8. Extending the app

| To add | Do |
| --- | --- |
| A screen | A feature module with a contract, view model and screen; register its Koin module in `initKoin`; add a `MonNavKey`, register it in `MonNavConfiguration`, add an `entry<...>` in `MonNavHost`. |
| A word source or language | A `PackSource` in `:tools:pack-converter`, added to `SOURCES`; a new `Language` if needed. |
| A language the server tokenizes | A tokenizer adapter and one line in `server/.../main.py` (see `server/README.md`); a `Language` entry in `:core:model`. The app needs no other change. |
| A new kind of pack data | A format in its module, a capability interface extending `PackReader`, a provider that retries on `PackClosedException`, a use case, and the UI. |
| A database change | Before release: update entities and `1.json`, delete the local database. After release: bump the `MonDatabase` version, add a `Migration` and a migration test. |

## 9. The server

The server has two kinds of domain (ADR 6). The **stateless** ones (`tokenize/`, `dictionary/`)
need only the packs baked into the image. The **stateful** ones (`accounts/`, `sync/`) keep
their data in Postgres (SQLAlchemy Core, Alembic migrations, ADR 8). They share the deployable but
not the failure domain: `/ready` ignores the database, and when Postgres is down only the account
and sync routes answer `503 database-unavailable`; tokenizing and lookups go on. It is meant to run
on Hetzner (ADR 7); the deploy files are not written yet, and `server/scripts/dev.sh --db` runs
the whole thing locally.

Mon's server (`server/`) is its own architecture quantum: it deploys on its own and is designed
for every client, including the web client and iOS, which have no local tokenizer (ADR 1). The app
adapts to the contract it publishes (`contract/openapi.json`, ADR 4).

```mermaid
flowchart LR
  subgraph App["App (Android, desktop)"]
    comp["CompositeTokenizerProvider"]
    pack["PackTokenizerProvider<br/>SudachiReader (offline)"]
    remote["RemoteTokenizerProvider<br/>RemoteTokenizer"]
    api["MonApi (:core:network)<br/>models generated from the contract"]
    comp -->|first| pack
    comp -->|otherwise| remote --> api
  end
  subgraph Server["Server (N stateless instances)"]
    http["/v1/tokenize, /v1/tokenizers,<br/>/v1/dictionary"]
    sudachi["SudachiPy (ja)"]
    spacy["spaCy (de)"]
    jmdict["JMdict (SQLite)"]
    http --> sudachi & spacy & jmdict
  end
  data[("mon-data releases")]
  api -->|HTTPS| http
  pack -.->|packs, latest| data
  Server -.->|packs pinned in data.lock.json,<br/>baked into the image| data
```

- **Which tokenizer.** An installed pack wins: it works offline and keeps the text on the device.
  Otherwise the server's tokenizer for the language, as `GET /v1/tokenizers` lists it. The id the
  server sends (`sudachipy-core@20260428`, `spacy-de_core_news_sm@3.8.0`) is stored in
  `tokenizedWith`.
- **When the server is down.** `RemoteTokenizerProvider` throws `TokenizerUnavailableException`,
  so the reading stays pending, and checks `/ready` in the background (30 s, doubling to 5 min).
  When the server answers, `changes` emits and `PendingTokenization` runs again, without a restart.
- **When the server changes its tokenizer.** An answer with another tokenizer id is not used (the
  tokens would be stored under the wrong id); the provider forgets the list and emits `changes`.
- **Same tokens on both sides.** The server uses the same Sudachi dictionary file as the app (ADR 3).
  `TokenizeContractTest` compares the app's Sudachi with the server's fixtures when the pack is on
  the machine. Known difference: the reading of a number joined across a separator ("3,000").
- **Accounts and sync.** Sign in with Google; the server issues its own tokens (ADR 9). Readings,
  saved words and review logs sync with `POST /v1/sync`: server versions for "what is new",
  last write wins per record for conflicts (ADR 10). The app side is `:core:account` (session) and
  `:core:sync` (engine, WorkManager on Android, a coroutine loop on the desktop). The whole flow,
  with a sequence diagram, is in [sync.md](sync.md).
- **Long texts.** `RemoteTokenizer` sends at most 50,000 characters per request, split at line
  breaks; the server splits further for Sudachi's input limit.
