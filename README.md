# Mon

A reading app for language learners: import a text, read it with furigana, tap a word to look it
up, and save it with the sentence it came from. Kotlin Multiplatform (Android, desktop, iOS) with
Compose Multiplatform, plus a Python server for tokenizing and dictionary lookups.

- [docs/architecture.md](docs/architecture.md): modules, layers and runtime flows of the app
- [server/README.md](server/README.md): the server, its API, and how to add a language
- [docs/adr/](docs/adr/README.md): architecture decisions
- [contract/](contract): the server's published contract (OpenAPI document and token fixtures)

## Tokenizers: one interface, two places

Both the app and the server define a tokenizer the same way: a **language**, an **id**
(`name@version`, stored with the tokens) and **tokenize(text)**, returning tokens with a surface, a
dictionary form, a reading and parts of speech. Joined, the surfaces are the text.

```kotlin
// core/tokenizer/.../Tokenizer.kt (app)
interface Tokenizer {
  val language: Language
  val id: String
  suspend fun tokenize(text: String): List<MonToken>
}
```

```python
# server/src/mon_server/tokenize/ports.py (server)
class Tokenizer(Protocol):
    language: str
    id: str
    max_chunk_bytes: int | None
    def tokenize(self, text: str) -> list[Token]: ...
```

In the app, `CompositeTokenizerProvider` asks an installed pack first (`SudachiReader`, offline)
and Mon's server otherwise (`RemoteTokenizer`). A reading whose language has neither stays
*pending* and is tokenized once one is available, also when the server comes back.

To add a language, see [server/README.md](server/README.md#adding-a-language).

## Build and run

```shell
./gradlew :androidApp:assembleDebug      # Android
./gradlew :desktopApp:run                # desktop
```

iOS: open [iosApp/](iosApp) in Xcode. The server: see [server/README.md](server/README.md#running-it).
To run the app against a server on your computer, see
[Local full stack](server/README.md#local-full-stack).

Checks, as CI runs them:

```shell
./gradlew spotlessCheck jvmTest :tools:pack-converter:test :androidApp:assembleDebug
```

`./gradlew spotlessApply` fixes the formatting.
