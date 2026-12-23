# Yorozuya Cheat Sheet

Everything used in the code so far, one short line each. C# analogies where they help.
Sections: Kotlin language → Kotlin stdlib → Coroutines → Android platform → Compose runtime → Compose layout → Modifiers → Compose UI elements → Material 3 → Media3 → Room (+ kotlinx.serialization) → Gradle → Project code.

---

## 1. Kotlin language

| Construct | Meaning |
|---|---|
| `val` / `var` | Read-only / mutable variable (`readonly` / normal field in C#). |
| `fun name(a: Int): String` | Function declaration; return type after `:`. |
| `fun f() = expr` | Single-expression function, no `{ return }` needed. |
| Default args `x: Int = 512` | Parameter with default value; callers may skip it. |
| Named args `f(size = 40.dp)` | Pass arguments by name, any order. |
| `T?` | Nullable type. `Int` can't be null, `Int?` can (like `int` vs `int?`). |
| `?.` | Safe call: call only if not null, otherwise result is null. |
| `?:` (Elvis) | Fallback if left side is null: `artist ?: "Unknown"`, `controller ?: return`. |
| Smart cast | After `if (x == null) return`, compiler treats `x` as non-null. |
| No truthiness | `if (color)` doesn't compile for a `Color?`: a condition must be `Boolean`, write `if (color != null)` (unlike C++/Python). |
| Inferred common supertype | `x ?: y` with different types gets their common parent: `AppTheme? ?: NowBackground` → `Enum<*>`. The error shows up where the value is used, not on that line. |
| No smart cast on `by` / `var` properties | The value could change between check and use: `when (val l = lyrics) { is Found -> l.plain }` copies it into a local first. |
| `data class` | Class with auto `equals`/`hashCode`/`toString`/`copy` (like C# `record`). |
| `class A : B()` | Inheritance; `()` calls base constructor. |
| `enum class Tab(val label: String, val icon: Int)` | Enum whose values carry properties; each value is a constructor call `QUEUE("Queue", R.drawable.ic_queue)`. |
| enum instead of magic strings | `TagChange(TagField.ARTIST, …)` + `it.field == TagField.ARTIST`: a typo doesn't compile; `"Artist"` in two places would fail silently. |
| `val x = a ?: return y` | `return` is an expression, so it can sit right of `?:`: early exit, and after it `x` is non-null. |
| `fun List<Track>.withOverrides(...)` | Extension on a generic type: inside, `this` is the list, `map { }` works without a receiver. |
| `Tab.entries` | List of all enum values (`Enum.GetValues`). |
| `companion object` | Holder for "static" members. |
| `abstract class` / `abstract fun` | Can't be instantiated / no body, subclass implements it (same as C#). |
| `interface` with bodiless `fun` | Contract; Room generates the implementing class for a `@Dao`. |
| `@Volatile` | Field always read from memory, visible to all threads (C# `volatile`). |
| `by lazy { X() }` | Created on first access, once, thread-safe: the `@Volatile` + double check pattern in one word. `val httpClient by lazy { OkHttpClient() }` (`Http.kt`). |
| `synchronized(lock) { }` | Only one thread at a time inside the block (C# `lock`). |
| `const val` | Compile-time constant (C# `const`), primitives/String only. |
| `public` | Default visibility in Kotlin (unlike C#): writing it is redundant, just drop `private`. |
| `private` | Visible only inside the class/file. |
| `class A(private val x: T)` | Constructor parameter that is also a field (C# primary constructor). |
| `var x ... private set` | Public getter, private setter: anyone reads, only the class assigns. |
| `lateinit var` | Non-null `var` assigned later (e.g. in `onCreate`), not in constructor. |
| `inner class` | Nested class with access to the outer instance (plain nested = C# static nested). |
| `object : Interface { }` | Anonymous object implementing an interface. |
| `object LyricsCache { }` | Singleton (`static class`): created on first access, lives as long as the process, used by name `LyricsCache.get(id)`. |
| `override fun` | Override a base/interface member (explicit keyword required). |
| Shadowing | A local with the same name as a parameter hides it; Kotlin only warns ("Name shadowed"). |
| `@Annotation` | Metadata, e.g. `@Composable`, `@Stable`, `@OptIn`. |
| `@param:Annotation` | Use-site target: apply to the constructor parameter (not the property/field) of a `val` in a constructor. |
| `when (x) { A -> ...; else -> ... }` | Switch expression; returns a value. Exhaustive over enums → no `else`. |
| `when (val t = x) { ... }` | Bind the subject to a name usable in the branches. |
| `sealed interface X { data object A : X; data class B(val id: Long) : X }` | Closed set of variants (like a discriminated union): `when` is exhaustive without `else`. `data object` = singleton with a readable `toString`. |
| `is B ->` / `if (x is B)` | Type check + smart cast: inside, `x.id` is available without a cast. |
| `when { cond -> ... }` | `when` without subject = if/else-if chain. |
| `if` as expression | `val c = if (a) x else y` (no ternary operator in Kotlin). `else` is required; Python's `x if a else y` doesn't exist. |
| `if (x = true)` | Doesn't compile: assignment isn't an expression (in C++ it would be always true). A `Boolean` is used as is: `if (x)`. |
| Parameters are read-only | Function parameters are always `val`; assign to a local copy instead. |
| Early return | `if (!cond) return a` first, the main case below without nesting (like `?: return`). |
| `val ok = a == b` | A comparison is already a `Boolean`; no `if` needed. |
| Java method parameters | No default values from Kotlin: `prefs.getString(key, null)`, the default must be passed. |
| `return@LaunchedEffect` | Labeled return: exit only the lambda, not the outer function. |
| `return@rememberLauncherForActivityResult` | Same labeled return; the label is the name of the function the lambda was passed to. |
| `return` inside `use { }` / `withContext { }` | A plain `return` in a lambda would leave the outer function (or not compile in `withContext`): make the `when` the last expression instead, it becomes the lambda's result. |
| `try` as expression | `val r = try { a() } catch (e: IOException) { b }`: the value of the last line of the branch that ran. |
| Extension function `fun Track.toRef() = ...` | Declared outside the class, called like its method: `track.toRef()`; inside, `this` is the `Track` (C# extension method without `static`/`this`). |
| `suspend fun LazyListState.centerOn(...)` | Extension functions can be `suspend` too. |
| Function reference `mapNotNull(::parseLrcLine)` | Pass an existing function instead of a lambda (C# method group). |
| Smart cast limits | Doesn't work on a delegated `var x by remember {...}` (could change between check and use) → copy to a local `val` first; inside a lambda (runs later) → `x?.let { }`. |
| `when (val r = f()) { is A -> r.field; else -> ... }` | Bind the subject to a name; after `is A` it is smart-cast inside the branch. |
| `a != b` in a lambda where `a = !a` was meant | Compiles (the comparison result is dropped), does nothing. Studio greys it out as unused. |
| `class A(x: List<T>)` (no `val`) | Constructor parameter usable only while initializing fields (`private val index = x.groupBy { }`), not stored. |
| `for (x in list) { }` | Plain loop (`foreach`); clearer than `map` when the body changes counters. |
| `try { } catch (e: A) { } catch (e: B) { }` | Checked top to bottom: the more specific type goes first. |
| Lambda `{ x -> ... }` | Anonymous function; single param can be `it`. |
| Trailing lambda `f(a) { ... }` | Last lambda parameter goes outside `()`. `Screen{}` = an empty lambda passed as that parameter — compiles, does nothing. |
| `a = 1; b = 2` | `;` separates statements on one line (otherwise not needed). |
| Lambda with receiver | Inside `Row { }`, `this` is `RowScope` → `Modifier.weight` available. |
| Function types `() -> Unit`, `(Float) -> Unit` | Like `Action`, `Action<float>`. A lambda can be stored in a `val` and passed down: `val showMessage: (String) -> Unit = { ... }`. |
| Nullable function type `((Track) -> Unit)? = null` | Optional callback; check `!= null` before calling. |
| Suspend function type `suspend (Long) -> T?` | Callback that may suspend; callable only from a coroutine (`produceState`, `launch`). Pass a DAO method down without the screen knowing the database: `loadUserLyrics = { id -> dao.get(id) }` or `dao::get`. (`Func<long, Task<T>>`.) |
| `val f: (String) -> Unit = { new -> ... }` | Name, **type**, `=`, lambda. Without `=` → "Unexpected tokens". Same as `val f = { new: String -> ... }` (type inferred). |
| `onDragEnd = { f(x) }` vs `onDragEnd = f(x)` | With braces: a lambda, runs later. Without: `f` is called **now** and its result (`Unit`) is passed → type mismatch with `() -> Unit`. |
| `if (f != null) { { f(x) } } else null` | Outer `{ }` = `if` branch, inner `{ }` = lambda: wraps "call `f` with `x`" into `() -> Unit`. |
| Expression body `fun f(): Boolean = a != b` | `=` instead of `{ }`: the expression is returned (C# `=>`). A `{ }` body needs `return`, otherwise it returns `Unit`. |
| `"Removed \"${t.title}\""` | `\"` = quote inside a string, combined with a template. |
| Function type with receiver `A.(String) -> Unit` | Function called *on* an `A` (inside it `this` is `A`), e.g. `RowScope.() -> Unit` of `Row { }`. Own slot: `content: @Composable ColumnScope.() -> Unit`, called as `content()` inside a `Column`. |
| Parameter without default | Must be passed at **every** call: "No value passed for parameter 'x'". |
| `Unit` | "No value" type (`void`). |
| `LibraryStats` vs `libraryStats` | Names are case-sensitive: the class name used as a value → "Classifier 'X' does not have a companion object". |
| `60_000` | `_` in a number literal only for readability (C++14 `60'000`). |
| `by` (delegation) | `var x by mutableStateOf(0)` — reads/writes go through the delegate's `getValue`/`setValue`. |
| `class X(private val d: I = Impl()) : I by d` | Interface delegation: every member of `I` not overridden goes to `d` — a built-in decorator, no hand-written wrappers. A parameter default may use an earlier parameter (`DataSourceBitmapLoader(context)`). |
| `const val X = 90` (top level / `object`) | Compile-time constant (C# `const`). |
| Overload: two `fun f(a: Any)` / `fun f(t: Track)` | Picked by argument type, as in C#; one can call the other. |
| `private` at top level | Visible in this file only; without it — in the whole module. |
| `fun inner() { }` inside a function | Local function: sees the enclosing function's variables (`triggerSearch` in a dialog). |
| `x?.let { return y }` | `return` inside an inline lambda (`let`, `forEach`) leaves the whole function, not just the lambda. |
| `when (val r = result) { is A -> r.x }` | Fixes the value, so `is` smart-casts it — needed for a delegated `var` (`by remember`), which can't be smart-cast directly. |
| `catch (_: IOException)` | Exception not needed: `_` instead of a name. |
| String templates `"$x"`, `"${a.b}"` | String interpolation (`$"{x}"`). |
| `"\${x}"` | `\$` escapes the dollar: the text `${x}` is kept literally, no interpolation (and no compile error). |
| `16.dp + 8.dp` | `Dp` has `operator fun plus`, so dp values add like numbers. |
| `"🔀"` | Emoji as UTF-16 surrogate pair. |
| `or` | Bitwise OR (`|` in C#), e.g. combining flags. |
| `0 until n` | Range 0..n-1. |
| `list1 == list2` | Compares contents element by element (`SequenceEqual`), not references. |
| `==` on `data class` / `data object` | Compares contents: `Playlist(5) == Playlist(5)` is `true`. A plain `class` compares references. |
| Local used before declaration | Not allowed inside a function: a `val` must be declared above the code using it (move the user down). |
| `x in coll` / `!in` | Membership test (`Contains`). |
| `a to b` | Creates a `Pair(a, b)`. |
| `flow.collect { (a, b) -> }` | Destructuring in a lambda parameter: a `Pair` unpacked into two names (C# tuple deconstruction). |
| `val (x, y) = withContext(IO) { a to b }` | Return two values from a block as a `Pair` and destructure them right away. |
| `runCatching { f() }` | Runs `f`, catches any exception into a `Result` (here: ignored — "try, don't care if it fails"). |
| Local function `fun f() { }` inside a function | Visible only there, sees the outer locals like a closure; can be `suspend`. |
| `(path, list) ->` | Destructuring in lambda params (tuple deconstruction). |
| `val (a, b, c) = match.destructured` | Destructuring into locals (Python tuple unpacking): `val (min, sec, frac, text) = match.destructured`. |
| `"""raw string"""` | No escapes: `\d` stays `\d` (C# `@"..."`, Python `r"..."`), line breaks are kept. |
| `"""...""".trimIndent()` | Multi-line raw string without the common leading indentation, so it can be indented like the code. |
| `` fun `name with spaces`() `` | Backticks allow any characters in a name; used for test names that read like sentences. |
| `UPPER_SNAKE_CASE` | Convention for file-level constants: `private val LRC_LINE = Regex(...)`. |
| Named argument = parameter name | `LyricLine(timestampMs = x)` when the field is `timeMs` → "No parameter with name". |
| `Class::class.java` | Java `Class` object of a Kotlin class (`typeof`). |
| `import a.b.*` | Wildcard import. |

## 2. Kotlin standard library

| Function | Meaning |
|---|---|
| `listOf`, `emptyList()`, `emptySet()` | Immutable collections. |
| `mutableListOf<T>()`, `+=` | Mutable list, add element. |
| `take(n)`, `distinct()` | First `n` items / without duplicates. |
| `all { }`, `none { }` | True when the predicate holds for every / for no element; `fields.all { it == null }` reads better than five `&&`. |
| `maxByOrNull { }`, `sortedBy { }` | Largest element by a selector (null on an empty list) / sorted copy; `sortedBy { it.date ?: "9999" }` pushes missing dates last. |
| `firstNotNullOfOrNull { }` | First non-null result of the lambda; walks a list of wrappers and stops at the first real value. |
| `String?.equals(other, ignoreCase = true)` | Null-safe comparison on a nullable receiver: two nulls are equal, no `?.` needed. |
| `flatMap { }` | Map each element to a list and flatten one level (releases → media → tracks). |
| `java.util.UUID.randomUUID()` | Random unique id; `"${UUID.randomUUID()}.jpg"` = a file name that never repeats. |
| `File(dir, name)`, `dir.mkdirs()`, `file.delete()`, `file.outputStream()` | `java.io.File`: path, create folders, delete, write stream. |
| `input.copyTo(output)` | Copy one stream into another (both inside `use`). |
| `set + x`, `set - x` | New set with/without element (the old set is unchanged; a new object is what `mutableStateOf` notices). |
| `map { }` | Transform each item (`Select`). |
| `mapNotNull { }` | `map` dropping nulls. |
| `mapIndexed { i, x -> }` | `map` with the index. `list.mapIndexed { i, l -> if (i == idx) l.copy(t = ms) else l }` = new list with one item changed. |
| `filterNot { }` | Keep items for which the predicate is false. |
| `dropLastWhile { it.isBlank() }` | Drop items from the end while the predicate holds (trailing blank lines). |
| `s.ifEmpty { "♪" }` | The string itself, or the fallback if it's empty. |
| `data.copy(field = x)` | Copy of a data class with some fields changed (C# record `with { }`). |
| `associateBy { it.id }` | `Map` key → item (`ToDictionary`); `map[key]` returns `T?`. |
| `associate { it.a to it.b }` | `Map` from a pair per item (key and value both chosen). |
| `distinctBy { it.name }` | Keep the first item for each key, drop later duplicates (`DistinctBy`). |
| `toMutableMap()` | Mutable copy of a map. |
| `map.getOrPut(key) { create() }` | Existing value, or run the block, store its result under `key` and return it (`TryGetValue` + `Add`). |
| `apply { }` | Run block with the value as `this`, return the value: `list.toMutableList().apply { add(to, removeAt(from)) }`. |
| `toMutableList()` | Mutable copy of a list (the original is unchanged). |
| `removeAt(i)`, `add(i, x)` | Remove by index (returns the item) / insert at index. Together = move an item. |
| `forEachIndexed { i, x -> }` | Loop with index (`for` + counter). |
| `also { }` | Do something with the value (`it`), return the value itself: `build().also { instance = it }`. |
| `flatMap { }` | Each item → list, merged (`SelectMany`). |
| `filter { }` | Keep matching (`Where`). |
| `distinct()` | Drop duplicates (`Distinct`): `tracks.map { it.relativePath }.distinct().size` = number of folders. |
| `sumOf { it.duration }` | Sum of what the lambda returns (`Sum`); result type comes from the lambda (`Long` here). |
| `x.coerceAtLeast(0)` | `x`, but not less than `0` (`Math.Max(x, 0)`); also `coerceAtMost`, `coerceIn(a, b)`. |
| `groupBy { }` | Map key → list of items (`GroupBy`). |
| `groupingBy { it.key }.eachCount()` | `Map<key, count>` (SQL `GROUP BY ... COUNT(*)`). |
| `singleOrNull()` | The only element, or `null` if the list has 0 **or several** (`SingleOrDefault` without the exception). |
| `count { }`, `any { }` | Count matching / at least one matches. |
| `firstOrNull { }` | First match or null (`FirstOrDefault`). |
| `indexOfLast { }` | Index of the last match, `-1` if none (`FindLastIndex`). Current lyric line: `lines.indexOfLast { it.timeMs <= pos }`. |
| `indexOf(x)`, `indexOfFirst { }` | Index or -1. |
| `sortedBy`, `sortedByDescending` | Sorted copy (`OrderBy`). |
| `take(n)`, `joinToString(sep)` | First n items / join to string. |
| `toSet()` | Remove duplicates. |
| `.indices` | Range of valid indices; `i in list.indices` = "is `i` a valid index". |
| `shuffled()` | Shuffled copy of a list. |
| `filterIndexed { i, x -> }` | `filter` with the index: `filterIndexed { i, _ -> i != skip }`; `_` = unused parameter. |
| `listA + listB` | New list, `listA` followed by `listB` (`Concat`). |
| `subList(from, to)` | View of `[from, to)`; throws if the range is outside the list. |
| `toList()` | Own copy of a list, so nobody else can change what you store. |
| `isEmpty()`, `isNotEmpty()`, `isNullOrEmpty()` | Emptiness checks (last one also accepts null). |
| `split(",")` | Split string. |
| `lowercase()` | Lower-case copy of a string. |
| `text.toByteArray()` | String → bytes, UTF-8 by default. |
| `stream.bufferedReader().use { it.readText() }` | Read a whole `InputStream` as text and close it. |
| `error("msg")` | Throw `IllegalStateException(msg)`; handy after `?:`: `x ?: error("...")`. |
| `toLongOrNull()` | Parse, null on failure (`long.TryParse`). |
| `toLong()`, `toFloat()` | Numeric conversion. |
| `coerceAtLeast(0L)` | Clamp to minimum. |
| `"%d:%02d".format(a, b)` | printf-style formatting. |
| `String.format(Locale.US, "%+.1fs", x)` | Formatting with a fixed locale (decimal point, not comma). `%+.1f` = always a sign, one digit after the point. Pattern and arguments in **one** call: `String.format(Locale.US, "...".format(x))` formats twice, the locale is ignored. |
| `?.let { }` | Run block only if not null; value is `it`. |
| `x?.let { v -> Composable(v) }` | Draw something only while `x` is not null (e.g. a dialog for `actionTrack`). |
| `isNullOrBlank()` | On `String?`: `true` for `null`, `""` and whitespace only. Has a contract: after `!s.isNullOrBlank()` the compiler smart-casts `s` to `String` (like `[NotNullWhen(false)]`). |
| `a ?: b ?: ""` | Chained Elvis: first non-null value. |
| `s.ifBlank { "♪" }` | The string itself, or the lambda's value if it is blank. |
| `trim()`, `isNotBlank()` | Strip surrounding whitespace / has a non-space character. |
| `takeIf { cond }` | The value if `cond` is true, otherwise `null`. With `?.`: `s?.takeIf { it != "x" }`. |
| `sortedWith(compareBy({ a }, { b }))` | Sort by several keys (LINQ `OrderBy().ThenBy()`); `false` sorts before `true`, handy for "has X first". |
| `abs(x)` (`kotlin.math.abs`) | Absolute value. |
| `listOfNotNull(a, b, c)` | List of the non-null arguments: optional items drop out by themselves (`[ar:]` only when there is an artist). |
| `s.substringBeforeLast('.')` | Part before the last `.` (whole string if none): `"song.mp3"` → `"song"` (`Path.GetFileNameWithoutExtension`). |
| `list.associateBy { it.key }` | List → `Map` by key (LINQ `ToDictionary`); later duplicates win. |
| `val text = when (x) { A -> ".."; B -> if (c) ".." else ".." }` | `when` and `if` are expressions: pick a value, then call the UI once instead of repeating it in every branch. |
| `x as? Type` | Safe cast: `null` instead of an exception when `x` isn't `Type` (C# `as`). Plain `as` throws (C# `(Type)x`). `(lyrics as? Found)?.synced != null`. |
| `while (true) { ...; if (done) break; ... }` | Leave a loop early; `break` exits the innermost loop. |
| `run { }` | Run block with object as `this`. |
| `use { }` | Run block and close resource after (`using`). |
| `text.lines()` | Split into lines; handles `\n` and `\r\n`. |
| `Regex("...")`, `regex.find(s)` | Compile a regex (once, at file level) / first match as `MatchResult?`, `null` if none. Groups via `match.destructured` or `groupValues`. |
| `s.padEnd(3, '0')`, `s.take(3)` | Pad on the right to length 3 / first 3 characters: `"34"` → `"340"`, `"3456"` → `"345"`. |
| `500.milliseconds` | `kotlin.time.Duration` from a number. |

## 3. Coroutines (`kotlinx.coroutines`)

| Name | Meaning |
|---|---|
| Coroutine | Lightweight async task; `suspend` functions can pause it without blocking a thread (like `async/await`). |
| `delay(d)` | Suspend for a while (`await Task.Delay`). |
| `scope.launch { }` | Start a coroutine; returns a `Job`. Inside a coroutine, `launch` starts a child. |
| `job.cancel()` | Cancel a coroutine (e.g. one waiting in `showSnackbar` → the bubble disappears). No effect if it already finished. |
| `var job by remember { mutableStateOf<Job?>(null) }` + `job?.cancel(); job = scope.launch { }` | Only the latest search runs: the cancelled one throws at its next suspension point (`withContext` checks on return), so it can't overwrite newer results. A blocking `execute()` inside still finishes, its result is dropped. |
| `withContext(Dispatchers.IO) { }` | Run block on the I/O thread pool, then continue where we were; returns the block's last value: `val text = withContext(IO) { read() }` (`await Task.Run`). |
| `suspend fun f() = withContext(IO) { ... }` | The function moves itself off the main thread: callers can't forget it, and the compiler allows calls only from coroutines. Inside the lambda `return x` doesn't compile (`withContext` isn't `inline`): last expression or `return@withContext x`. |
| `CoroutineScope(SupervisorJob() + Dispatchers.Main)` | Own scope where there is none (a `Service`): `Main` for player access, `SupervisorJob` so one failure doesn't cancel the rest. `scope.cancel()` in `onDestroy`. |
| `this@PlaybackService` | Labeled `this`: inside `launch { }` plain `this` is the coroutine scope; the label picks the outer class (e.g. as a `Context`). |
| `Dispatchers.IO` | Thread pool for disk/network waiting. |
| `Dispatchers.Default` | Thread pool sized by CPU cores, for computation (Palette walking pixels, parsing big data). |
| `suspend fun` | Function that can pause a coroutine; callable only from a coroutine (`async Task`). |
| `Flow<T>` | Stream of values over time (`IAsyncEnumerable`/`IObservable`); Room emits a new value on every table change. |
| `flow.collect { v -> ... }` | Suspend loop over the values (`await foreach`); never ends for a Room `Flow`, so it stops only when its scope is cancelled. |
| `flowOf(x)` | `Flow` that emits one fixed value (e.g. `flowOf(emptyList())` as a "nothing" branch). |
| `remember(id) { if (id == null) flowOf(null) else dao.observe(id) }.collectAsState(initial = null)` | Observe a row of the current item: the key gives a new `Flow` when the item changes, `flowOf(null)` when there is none. |
| `flow.first { cond }` | Suspend until the flow emits a matching value, return it. |
| `combine(flowA, flowB) { a, b -> a to b }` | One `Flow` that emits whenever either emits, with the latest of both (Rx `CombineLatest`). |
| `Mutex()` + `mutex.withLock { }` | Suspending lock: callers queue instead of blocking a thread (C# `SemaphoreSlim(1).WaitAsync()`, not `lock`). Used as one gate for all MusicBrainz requests, so a rate limit holds app-wide. |
| `return@withLock x` from inside `repeat { }` | A non-local return through several lambdas works because `withLock`, `repeat` and `let` are all `inline` — their bodies are compiled into the calling function. Impossible with a non-inline lambda. |
| `CancellationException` | Thrown inside a coroutine when it is cancelled. A general `catch (e: Exception)` would swallow it: put `catch (e: CancellationException) { throw e }` before it. Catching only specific types (`IOException`, `SerializationException`) lets it pass by itself. |
| (Media3) `Player.Listener.onEvents(player, events)` | Called once after every batch of player events (seek, track change, ready, pause); good place to refresh values that only change through events. |
| (Media3) `onPlaybackStateChanged(state)` | `STATE_IDLE` → `BUFFERING` → `READY` → `ENDED`; not the same as playing/paused (`onIsPlayingChanged`). Change the player from inside a callback via `mainHandler.post { }`. |
| (Media3) `STATE_ENDED` + `playWhenReady` | After the end `playWhenReady` stays `true`: a seek alone would start playback, `pause()` first. |
| (Media3) `MediaMetadata.Builder().setTitle().setArtist().setAlbumTitle()` on `MediaItem.Builder().setMediaMetadata()` | Shown by the notification / lock screen / Bluetooth; set fields override the file's tags. |
| (Media3) `player.replaceMediaItems(from, to, items)` | Replace a range in one call (one timeline update). Same uri → updated in place, playback continues. |
| (Media3) `MediaMetadata.Builder().setArtworkUri(uri)` | Where the notification gets the picture; turned into a bitmap by the session's `BitmapLoader`. Embedded art comes as `artworkData` (extracted by ExoPlayer). |

## 4. Android platform

| Name | Meaning |
|---|---|
| `Context` | App's handle to the system: resources, services, prefs, `contentResolver`. |
| `MediaStore.createDeleteRequest(resolver, uris)` | `PendingIntent` whose system dialog asks to delete those files (API 30+); the dialog names the file, so no confirmation of your own. |
| `ActivityResultContracts.StartIntentSenderForResult()` | Launcher contract for a `PendingIntent` that belongs to another process; the result carries only `resultCode`. |
| `IntentSenderRequest.Builder(pendingIntent).build()` | Wraps the `PendingIntent` for that launcher. |
| `Activity.RESULT_OK` | The user confirmed; anything else = cancelled. |
| `MediaStore.Audio.Media.ALBUM_ARTIST` / `.GENRE` | Extra tag columns (API 30+). `GENRE` is filled from the scanner's own table, so it is often null even when the file has the tag; `ALBUM_ARTIST` often comes back as `""`. |
| `ComponentActivity` | Base class of a screen (activity); `MainActivity` extends it. |
| `onCreate(savedInstanceState: Bundle?)` | Lifecycle callback: activity/service created. |
| `onDestroy()` | Lifecycle callback: about to be destroyed. |
| `super.onCreate(...)` | Call base implementation (`base.` in C#). |
| Activity recreation | Rotation, dark mode, font size, language, split screen destroy and recreate the Activity: `remember` state is lost, `rememberSaveable` survives. |
| `android:screenOrientation="portrait"` | On `<activity>` in `AndroidManifest.xml`: lock orientation. Ignored on large screens (≥ 600 dp) from Android 16 with targetSdk 36+. |
| `Bundle` | Key-value container passed between components; `Bundle.EMPTY`. |
| `Intent` | Message describing what to open/do. |
| `PendingIntent.getActivity(...)` | Intent the system may fire later for us (notification tap). |
| `FLAG_IMMUTABLE`, `FLAG_UPDATE_CURRENT` | PendingIntent flags: required immutability / reuse and update existing. |
| `ComponentName(context, Cls::class.java)` | Address of an app component (our service). |
| `Uri` | Address of a resource (`content://...`). |
| `ContentResolver` / `contentResolver` | Middleman to content providers (MediaStore, contacts...). |
| `contentResolver.query(uri, projection, selection, args, sort)` | SQL-like query → `Cursor`. |
| `contentResolver.loadThumbnail(uri, Size, null)` | Decode a small preview (embedded cover) → `Bitmap`. |
| `Cursor` | Result rows: `moveToNext()`, `getColumnIndexOrThrow()`, `getLong()`, `getString()`. |
| `ContentUris.withAppendedId(base, id)` | Uri of one row (one track). |
| `MediaStore.UNKNOWN_STRING` | `"<unknown>"`, what MediaStore returns for missing tags (not `null`). |
| `MediaStore.Audio.Media` | System audio table: `_ID`, `TITLE`, `ARTIST`, `ALBUM`, `DURATION`, `RELATIVE_PATH`, `DISPLAY_NAME` (file name with extension), `IS_MUSIC`. Without a title tag, `TITLE` = file name without extension. |
| `MediaStore.Audio.Media.getContentUri(VOLUME_EXTERNAL)` | Uri of the whole audio table. |
| `android.util.Size(w, h)` | Width/height pair. |
| `SharedPreferences` | Small private key-value storage (XML file). |
| `getSharedPreferences(name, MODE_PRIVATE)` | Open prefs file only our app can read. |
| `prefs.getString/getInt/getLong/getBoolean/getStringSet(key, default)` | Read with default for missing key. |
| `prefs.edit().putX(...).apply()` | Batch write, saved asynchronously (`commit()` blocks). |
| `prefs.edit().remove(key).apply()` | Delete a key; `getX(key, default)` returns the default again. |
| `Context.MODE_PRIVATE` | Outside an Activity/Service (e.g. in a composable) the constant needs the `Context.` prefix. |
| `Manifest.permission.READ_MEDIA_AUDIO` | Runtime permission to read audio files. |
| `<uses-permission android:name="android.permission.INTERNET" />` | Network access. Normal (not dangerous) permission: granted at install, no dialog. Forgotten → `SecurityException` from deep inside the network stack. |
| `Log.d("Lyrics", "msg")` | Debug line in Logcat (`android.util.Log`); filter `package:mine tag:Lyrics`. |
| `ContextCompat.checkSelfPermission(...)` | Is the permission granted? Compare with `PackageManager.PERMISSION_GRANTED`. |
| `ActivityResultContracts.RequestPermission()` | Contract for the system permission dialog. |
| SAF (Storage Access Framework) | System file dialogs: the user picks the file or place, the app gets a `Uri` to it. No storage permission needed. |
| `ActivityResultContracts.CreateDocument("application/json")` | "Save as" dialog; `launch("name.json")` = suggested name; result `Uri?` (`null` = cancelled). |
| `ActivityResultContracts.OpenDocument()` | "Open file" dialog; `launch(arrayOf("application/json"))` = allowed MIME types; result `Uri?`. |
| `launch(arrayOf("*/*"))` | Any file: for types without a standard MIME (`.lrc`); check the size before reading. |
| `contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }` | File size from a `Uri` without reading it. |
| `contentResolver.openOutputStream(uri)` / `openInputStream(uri)` | Write / read stream for a `content://` Uri; may return `null`. Blocking, so inside `withContext(Dispatchers.IO)`. |
| `openOutputStream(uri, "wt")` | Write + truncate: the default `"w"` may leave the tail of a longer old file. |
| `CreateDocument("application/octet-stream")` | For files without a standard MIME (`.lrc`): with `text/plain` the provider may append `.txt`. Never overwrites: an existing name becomes `name (1).ext`. |
| `ActivityResultContracts.OpenDocumentTree()` | "Pick a folder" dialog; `launch(null)` = no initial location; result = tree `Uri?` (`content://...tree/...`). |
| `takePersistableUriPermission(uri, flags)` | Keep a SAF grant across restarts (otherwise it dies with the process). `releasePersistableUriPermission` gives it back; throws `SecurityException` if not held. Limited number per app. |
| `FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION` | Intent flags combined with bitwise `or`. |
| `DocumentFile.fromTreeUri(context, uri)` | (`androidx.documentfile`) `File`-like wrapper over a tree Uri: `name`, `canWrite()`, `findFile(name)`, `createFile(mime, name)`, `.uri`. Every call queries the provider (`findFile` lists the whole folder) → `Dispatchers.IO`. |
| `onClick = { launcher.launch(x) }` | A launcher is an object, not a function: `onClick = launcher` doesn't compile, `{ launcher }` compiles and does nothing. |
| `R.drawable.name` | Generated `Int` id of a file in `res/drawable/`; not the image itself. |
| `res/font/x.ttf` → `R.font.x` | Font resource; file names lowercase with underscores. |
| Variable font | One file holding all weights on a `wght` axis (e.g. 300–700); static fonts are one weight per file. |
| `colorResource(android.R.color.system_accent1_500)` | System wallpaper accent color (Android 12+). |
| `@DrawableRes` | Marks an `Int` as a drawable id, so Android Studio flags wrong ids. |
| Vector Asset | Android Studio: right-click `res` → New → Vector Asset, adds Material icons as XML. |
| Refactor → Rename (Shift+F6) | Renames a function/file and updates every call and import; git sees a rename. |
| Optimize Imports (Ctrl+Alt+O) | Removes unused (grey) imports. Alt+Enter on a red name adds a missing one. |
| `git status` `AM` | Added to the index, then modified: `git add` again, or the old version is committed. |
| `Build.VERSION.SDK_INT` | Android version of the device (theme uses it). |
| `IOException` | I/O error (missing cover, unreadable file). |
| `Handler(Looper.getMainLooper())` | Posts work to the main thread's message queue. `handler.post { }` runs the block a bit later, after the current work (e.g. listener dispatch) finishes (`Dispatcher.BeginInvoke`). |
| `adb logcat -d -b crash` | Print the crash log buffer of the connected device (stack trace of the last crashes). |
| `enableEdgeToEdge()` | Draw behind status/navigation bars. |
| `setContent { }` | Put a Compose UI into the activity. |
| `context.filesDir` | App's private folder: no permission, deleted with the app. |
| `Uri.fromFile(file)`, `"https://…".toUri()` | `File` → `file://` uri / String → `Uri` (`androidx.core.net.toUri`, KTX for `Uri.parse`). |
| `rememberLauncherForActivityResult(PickVisualMedia()) { uri -> }`, `launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))` | System Photo Picker: no permission, temporary read access to the picked image only. |
| `loadThumbnail(audioUri, …)` | For audio: the embedded picture, or else `cover.jpg` / `folder.jpg` from the same folder (MediaProvider). |

## 5. Compose runtime and state

| Name | Meaning |
|---|---|
| `@Composable` | Function that describes UI; re-run ("recomposed") when the state it reads changes. |
| Recomposition | Compose calling the composable again with new state. |
| `remember { }` | Keep a value across recompositions (lost when leaving composition). |
| `remember(key1, key2) { }` | Recompute when a key changes. |
| `val lines = remember(text) { parse(text) }` | Derived value cached by key (like `useMemo`): the single source of truth stays `text`, the list is recomputed only when it changes. |
| `rememberSaveable { mutableStateOf(x) }` | Like `remember`, but survives Activity recreation (rotation, dark mode switch, process death). Only `Bundle` types (numbers, `String`, enum, …) without a custom `Saver`; save an id, not a `Track`. Lost when the composable leaves composition, like `remember`. |
| `mutableIntStateOf(0)` | `Int` state without boxing (lint warns on `mutableStateOf(0)`); `mutableLongStateOf`, `mutableFloatStateOf` too. |
| `var copy by remember(src) { mutableStateOf(src) }` | Local editable copy of a parameter, reset whenever a new `src` arrives (e.g. list reordered while dragging, reset by the database). |
| `mutableStateOf(x)` | Observable value; writing it triggers redraw of readers. |
| `var x by remember { mutableStateOf(...) }` | Standard pattern for local UI state. `var x = remember { value }` without `mutableStateOf` is a plain local: assigning it doesn't redraw anything. |
| `mutableStateOf<Track?>(null)` | Explicit type when the initial value is `null` (otherwise the type would be `Nothing?`). |
| `mutableStateOf<QueueSource>(QueueSource.Library)` | Same for a sealed type: without `<QueueSource>` the type would be `Library` only and other variants couldn't be assigned. |
| Composable calls only in composables | `remember` etc. can't be called inside `LaunchedEffect { }` (a coroutine) or `onClick` — "@Composable invocations can only happen from the context of a @Composable function". |
| `getValue` / `setValue` imports | Needed for `by` with state. |
| `@Stable` | Promise to Compose that changes are reported through state. |
| `LaunchedEffect(keys) { }` | Run a coroutine when entering composition / when keys change; cancelled on leave. `Unit` key = once. |
| `LaunchedEffect(isDragged) { if (isDragged) paused = true else { delay(3.seconds); paused = false } }` | Timer that resets itself: a key change cancels the running `delay`, no manual cancel needed. |
| `listState.interactionSource.collectIsDraggedAsState()` | `State<Boolean>`: the user's finger drags the list. Unlike `isScrollInProgress`, not `true` for the app's own `animateScrollToItem`. |
| `snapshotFlow { state.x }` | Turn Compose state reads into a `Flow`: the block re-runs and emits when the state it read changes. |
| `snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }` | Wait until the list is measured before using its size (it is `0` on the first effect run). |
| `val x by remember(k) { derivedStateOf { f(state) } }` | Computed state: re-evaluated on every change of `state`, but reports a change only when the **result** changes. Current lyric line from the position: recompose on line change, not every 500 ms. |
| Deferred state read `value: () -> Long` | Pass a lambda (`{ player.position }`) instead of the value: the state is read inside the child, so only the child recomposes, not the caller. Same as passing the whole `player` to `PlayerSeekBar`. |
| `rememberCoroutineScope()` | Scope for starting coroutines yourself, e.g. from `onClick`; cancelled when the composable leaves. |
| `flow.collectAsState(initial)` | `Flow` → Compose `State`; recomposes on each new value. Wrap the flow in `remember { }` so it isn't recreated. |
| `DisposableEffect(key) { ... onDispose { } }` | Effect with cleanup when leaving composition. On a key change: old `onDispose` first, then the body again. `onDispose { }` must be the last expression. Use it instead of `LaunchedEffect` when something must be undone on exit: `DisposableEffect(showLyrics) { player.fastPolling = showLyrics; onDispose { player.fastPolling = false } }`. |
| `DisposableEffect(Unit) { on(); onDispose { off() } }` | Once on enter, cleanup on leave (editor: `fastPolling`). |
| `DisposableEffect(flag) { if (flag) on(); onDispose { off() } }` | Side effect derived from state, not set in `onClick`: re-applied after recreation, undone on change and on leave (editor: pause at end while `started`). Compose runs the leaving screen's `onDispose` before the new screen's effects. |
| `produceState(initial, key) { value = ... }` | Coroutine that produces state; returns `State`, read `.value` (or `val x by produceState<T>(...)`). The key restarts only the coroutine, **the state keeps the previous value**: reset it (`value = Loading`) at the start, or the old track's data stays on screen. |
| `LocalContext.current` | Current `Context` inside a composable. |
| `LocalUriHandler.current.openUri(url)` | Open a link in the browser (an `Intent` inside). |
| `LocalClipboard.current` + `scope.launch { clipboard.setClipEntry(entry) }` | Copy to the clipboard. `setClipEntry` is `suspend` → called in a coroutine from `rememberCoroutineScope()`, not directly in `onClick`. Replaces deprecated `LocalClipboardManager.setText(AnnotatedString(x))`. |
| `ClipData.newPlainText(label, text).toClipEntry()` | Android `ClipData` (label = for the system, not pasted) wrapped into Compose `ClipEntry` for `setClipEntry`. Android 13+ shows its own "Copied" popup. |
| `clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()` | Read text from the clipboard (`suspend`); `null` when empty or not text. Android 12+ shows "pasted from your clipboard". |
| `CompositionLocal` `.current` | Read only in a composable body, not inside `onClick` (not composable): `val h = LocalUriHandler.current` at the top, `h.openUri(...)` in the lambda. |
| `rememberLauncherForActivityResult(contract) { result -> }` | Launcher for system dialogs (permission, file save/open). `launcher.launch(...)`. Must be declared after everything its lambda uses. |
| `rememberLazyListState()` | Scroll state of a `LazyColumn`. |
| `remember(key) { LazyListState() }` | New scroll state each time `key` changes (e.g. per opened playlist). |
| Effect placement | Effects live as long as their composable. A tab screen leaves composition when switched away, so an effect that must always run belongs in a parent that's always composed. |
| `BackHandler(onBack = ...)` | Intercept system back (gesture/button) while this composable is shown (`androidx.activity.compose`). |
| State hoisting | State goes down as parameters, events go up as callbacks. |
| Slot parameter `dragHandle: (@Composable () -> Unit)? = null` | Caller passes a piece of UI to draw inside the component; `null` = nothing. Same idea as `title = { Text(...) }` in `AlertDialog`. |
| Parameter order convention | Required parameters → `modifier: Modifier = Modifier` → optional parameters. |
| `rememberXxx()` naming | Composable that creates and keeps an object; lowercase because it returns a value. |

## 6. Compose layout

| Name | Meaning |
|---|---|
| `Column { }` | Children vertically. `horizontalAlignment`, `verticalArrangement`. |
| `Modifier.verticalScroll(rememberScrollState())` | Makes a plain `Column` scroll (all children built at once); for a few items instead of `LazyColumn`. |
| `Row { }` | Children horizontally. `verticalAlignment`, `horizontalArrangement`. |
| `Box { }` | Children stacked on top of each other, in declaration order (first = bottom layer). `contentAlignment`. |
| `Modifier.matchParentSize()` | `BoxScope` only: take the `Box` size without affecting it (background layers; the content decides the size). `fillMaxSize()` would size the `Box` itself. |
| `Spacer(Modifier...)` | Empty gap. |
| `Modifier.weight(1f)` | On a **child** of `Row`/`Column`: take the parent's free space (width in `Row`, height in `Column`); unweighted children keep their own size. On the parent itself it would stretch the parent in *its* parent. Like `*` in a WPF Grid / `flex-grow: 1`. |
| `LazyColumn(state, contentPadding) { items(list) { } }` | Scrollable list that only builds visible rows (RecyclerView). |
| `items(list) { item -> }` | One row per list element inside `LazyColumn`. |
| `itemsIndexed(list) { index, item -> }` | Same with the index (e.g. highlight `index == currentIndex`). `import androidx.compose.foundation.lazy.itemsIndexed`. |
| `LazyColumn` inside `verticalScroll` | Crash: the outer scroll measures with infinite height. Each `when` branch picks its own container instead. |
| `LazyListState` | `layoutInfo.visibleItemsInfo` (index, size), `viewportStartOffset/EndOffset`, `animateScrollToItem(i, offset)` (suspend, animated). |
| `listState.requestScrollToItem(i, offset)` | Not suspend: "start from item `i` on next measure". Works while the list isn't shown, with no animation. |
| `layoutInfo.totalItemsCount` | `0` until the list has been measured with items (a fresh `LazyListState` has no layout). |
| Item fully visible | `item.offset >= viewportStartOffset && item.offset + item.size <= viewportEndOffset`; `visibleItemsInfo` also lists items cut by the edge. |
| `items(list, key = { it.id }) { }` | Stable key per row, so rows keep their state when the list changes. Needs `import androidx.compose.foundation.lazy.items`. |
| `PaddingValues(bottom = 140.dp)` | Padding description (used for `contentPadding`, Scaffold `innerPadding`). |
| `Alignment.Center`, `CenterVertically`, `CenterHorizontally`, `BottomCenter` | Alignment options. |
| `Arrangement.SpaceBetween` | First at start, last at end, space between. |
| `Arrangement.SpaceEvenly` | Equal gaps everywhere, including edges. |
| `Arrangement.End` | All children pushed to the end (right in LTR), in code order. |
| `Spacer(Modifier.weight(1f))` in a `Row` | Takes all free width: children before it go left, after it go right. |
| Two `weight(1f)` children | The free space is split between them equally; `if (!showLyrics) Spacer(weight(1f))` keeps only one. |
| `Dp`, `.dp` | Density-independent pixels: `16.dp`. |
| `WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()` | Height of the system navigation/gesture bar as `Dp`. |
| `Modifier.imePadding()` | Bottom padding = keyboard height, animated with the keyboard. Needed with edge-to-edge (`targetSdk` 35+), where `adjustResize` no longer shrinks the window. |
| `val c by animateColorAsState(target, tween(600), label = "x")` | Color that moves smoothly to `target` (re-targets mid-animation). `import androidx.compose.animation.animateColorAsState`; `tween(ms)` from `animation.core`. Animate to `Color.Transparent`, not `null`. Also `animateFloatAsState`, `animateDpAsState`. |
| `Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)` | Tell children these insets are already applied, so `imePadding()` doesn't add the navigation bar a second time. |
| `LazyVerticalGrid(columns = GridCells.Fixed(3)) { items(list, key = { }) { } }` | `LazyColumn` in several columns. Inside a dialog give it `heightIn(max = …)`: a lazy list needs a bounded height. |
| `Modifier.aspectRatio(1f)` | Height = width: a square of the available width. |

### Reorderable (`sh.calvin.reorderable`)
| Name | Meaning |
|---|---|
| `rememberReorderableLazyListState(listState) { from, to -> }` | Wraps a `LazyListState`; the lambda runs each time the dragged item passes another (several times per drag). `from.index` / `to.index`. |
| `ReorderableItem(state, key) { isDragging -> }` | Makes a `LazyColumn` row movable; `key` must match the `items(key = ...)` key. |
| `Modifier.draggableHandle(onDragStarted, onDragStopped)` | Drag starts only from this element (inside `ReorderableItem`); `onDragStopped` = finger released, the place to save. |

## 7. Modifiers (chained, applied in order)

| Modifier | Meaning |
|---|---|
| `Modifier` | Empty start of a chain; convention: every composable takes `modifier: Modifier = Modifier`. |
| `fillMaxSize()`, `fillMaxWidth()` | Take all available space / width. |
| `size(48.dp)`, `width()`, `height()` | Fixed size. |
| `aspectRatio(1f)` | Height = width × ratio (square). |
| `padding(...)` | Space around content; order matters: `.padding().clickable()` leaves the padding outside the tap area, `.clickable().padding()` includes it. |
| `weight(1f)` | Share leftover space in `Row`/`Column` (only in `RowScope`/`ColumnScope`). Not inside a nested `Box`: `@LayoutScopeMarker` hides the outer scope, so the child must be a direct child of the `Column`. |
| `weight` + `verticalScroll` | On the same `Column` → crash (scrolling measures with infinite height, weight needs a finite one). Put a `Box(Modifier.weight(1f).verticalScroll(...))` inside instead: weight sets its height, scroll works within it. |
| `heightIn(min = 48.dp)` | At least this tall, may grow (unlike `height`, which clips bigger content). Before `padding` = size of the whole element. |
| `align(...)` | Position a child inside `Box` (only in `BoxScope`). |
| `clickable(onClick = ...)` | Make tappable. |
| `combinedClickable(onClick, onLongClick)` | Tap + long press in one modifier; `onLongClick = null` = no long press. |
| `background(color)` | Fill background. |
| `clip(shape)` | Cut content to a shape. |
| `RoundedCornerShape(4.dp)` | Rounded rectangle shape. |
| `blur(40.dp)` | Blur the element (GPU `RenderEffect`, API 31+; we have minSdk 33). `import androidx.compose.ui.draw.blur`. |
| `alpha(0.5f)` | Opacity of the whole element, `0f`–`1f` (WPF `Opacity`). `import androidx.compose.ui.draw.alpha`. `f` = `Float`; `0.5` alone is a `Double`. |
| `Modifier.basicMarquee()` | Scrolls text that doesn't fit back and forth instead of clipping it; for one prominent label (the Now title), not for list rows. |

## 8. Compose UI elements

| Name | Meaning |
|---|---|
| `Text(text, style, color, maxLines, overflow, textAlign)` | Text label. |
| `TextOverflow.Ellipsis` | Cut overflow with "…". |
| `TextAlign.Center` | Center text lines. |
| `Font(R.font.x, FontWeight.Medium, FontStyle.Italic)` | One font file and the weight/style it covers. |
| `FontFamily(Font(...), Font(...))` | One typeface in several variants; Compose picks a `Font` by weight + style. Different typefaces = different families. A variable font is listed once per weight. |
| `TextStyle.copy(fontFamily = ...)` | Same style with one field changed (data class `copy`). |
| `Image(bitmap, contentDescription, contentScale, modifier)` | Draw an `ImageBitmap`. `contentDescription = null` = decorative. |
| `Icon(painter, contentDescription, tint)` | Small tinted icon (Material 3); `contentDescription` has no default, must be passed (`null` = decorative); color comes from the surrounding component unless `tint` is set, so the XML `android:tint` doesn't matter. `contentDescription` = what TalkBack reads. |
| `painterResource(R.drawable.x)` | Load a drawable resource (e.g. vector XML) as a `Painter`. |
| `CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)` | Spinner; small one in place of a button icon while busy. |
| `ButtonDefaults.IconSpacing` | Standard gap between a button's icon and its text: `Spacer(Modifier.size(ButtonDefaults.IconSpacing))`. |
| `ContentScale.Crop` | Fill the box, trim overflow, keep proportions. |
| `ImageBitmap`, `Bitmap.asImageBitmap()` | Compose bitmap type / conversion from Android `Bitmap`. `imageBitmap.asAndroidBitmap()` — the other way, no copy. |
| `Color(argbInt)`, `color.copy(alpha = 0.6f)` | Compose color from an ARGB `Int` / same color with another opacity (scrim). Import `androidx.compose.ui.graphics.Color`, **not** `android.graphics.Color` (no such constructor → "Too many arguments"). In Compose code pick the `androidx.compose.*` import. |

## 9. Material 3

| Name | Meaning |
|---|---|
| `MaterialTheme` | Provides `colorScheme` and `typography` to children. |
| `MaterialTheme.colorScheme.primary/onSurface/surfaceVariant` | Theme colors. |
| `MaterialTheme.typography.displayLarge/headlineMedium/headlineSmall/bodyLarge/bodyMedium/bodySmall/labelSmall` | Text styles. |
| `Typography()` | Material 3 default text styles (15 roles: display/headline/title/body/label × Large/Medium/Small); `Typography(titleLarge = ...)` overrides chosen ones. |
| `dynamicDarkColorScheme(context)` / `dynamicLightColorScheme` | Color scheme from the wallpaper (Android 12+). |
| `rememberDynamicColorScheme(seedColor, isDark, isAmoled)` | MaterialKolor: full scheme from one seed color. (Its `ImageBitmap.themeColor()` is deprecated in 6.0 — we use Palette.) |
| `YorozuyaTheme(theme, mode, amoled) { }` | Our theme (`ui/theme`): wallpaper colors or a MaterialKolor seed scheme, light/dark/system, optional pure black; `typography = Typography` from `Type.kt`. |
| `Scaffold(bottomBar = { }, snackbarHost = { }) { innerPadding -> }` | Screen skeleton with slots; `innerPadding` = space bars take. |
| `SnackbarHostState` | Holds the shown message: `showSnackbar(text, duration)` (suspend), `currentSnackbarData?.dismiss()`. |
| `SnackbarHost(state) { data -> }` | Draws messages; optional lambda = custom look, `data.visuals.message` = text. |
| `SnackbarDuration.Short/Long/Indefinite` | How long a message stays (Short ≈ 4 s). |
| `NavigationBar { NavigationBarItem(selected, onClick, icon, label) }` | Bottom tab bar (80dp by default, system inset included in its height). `label = null` → icon only. |
| `Surface(color, contentColor, shape, tonalElevation)` | Background container; `contentColor` colors text inside; elevation tints color. |
| `Surface(onClick = { }, ...)` | Tappable surface overload: ripple + "button" semantics. Children's own buttons still get their taps. |
| `LinearProgressIndicator(progress = { 0.5f }, modifier)` | Read-only progress line; `progress` is a lambda read at draw time. |
| `RoundedCornerShape(50)` (Int) | Corner radius in percent of the size: 50 = fully round ends (pill). With `.dp` it's a fixed radius. |
| `colorScheme.inverseSurface/inverseOnSurface` | Contrasting colors for bubbles (dark in light theme). |
| `TextButton(onClick = { action }) { Text(...) }` | `onClick` runs once on tap; trailing `{ }` is what's drawn, runs on every recomposition - no actions there. |
| `TextButton(onClick) { }` | Flat button with content. |
| `IconButton(onClick, modifier = Modifier.size(64.dp)) { Icon(..., modifier = Modifier.size(48.dp)) }` | Round tappable area (48dp by default) for an icon; size on the button = touch area, on the icon = picture. |
| `AlertDialog(onDismissRequest, title, text, confirmButton, dismissButton)` | Compose dialog (`androidx.compose.material3`, **not** `android.app.AlertDialog`). |
| `LazyColumn(Modifier.heightIn(max = 400.dp))` in `AlertDialog` | The dialog doesn't scroll its content: without a cap a long list pushes the buttons off the screen. |
| `OutlinedTextField(keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { }))` | Keyboard's Enter becomes 🔍 (`ImeAction` only changes the key) and `KeyboardActions` handles the press. `trailingIcon = { IconButton(...) }` = button inside the field. |
| `OutlinedTextField(value, onValueChange, singleLine, placeholder)` | Text input with outline; `value` comes from state, `onValueChange = { name = it }`. |
| `TextButton(onClick, enabled = cond)` | Disabled (grey, not tappable) when `enabled` is false. |
| `Slider(value, onValueChange, onValueChangeFinished)` | Draggable 0..1 bar. |
| `Checkbox(checked, onCheckedChange)` | Checkbox; put it in a `Row` with `clickable` so the text toggles it too. |
| `RadioButton(selected, onClick)` | One-of-many choice. |
| `Switch(checked, onCheckedChange)` | On/off toggle. |
| `SingleChoiceSegmentedButtonRow { SegmentedButton(selected, onClick, shape = SegmentedButtonDefaults.itemShape(i, n)) { } }` | Connected row of options, one selected. |
| `FilterChip(selected, onClick, label)` | Standalone toggle chip; a row of them inside `Modifier.horizontalScroll(rememberScrollState())` never gets squeezed on a narrow screen. |
| `HorizontalDivider()` | Horizontal line. |
| `VerticalDivider(Modifier.height(40.dp))` | Vertical line; give it a height inside a `Row`. |
| `OutlinedCard(modifier, border) { content }` | Card with an outline; content goes into the trailing lambda (without it the card is empty). `border = BorderStroke(2.dp, color)` or `CardDefaults.outlinedCardBorder()` (default). |
| `IconButton(onClick, enabled = cond)` | Disabled = grey, not tappable; a tap on a disabled button falls through to a clickable parent. |
| `ListItem(headlineContent, supportingContent, leadingContent, trailingContent, modifier)` | Ready-made list row with slots: main text, grey line under it, left icon, right value. Styles come from the slot (no `style`/`color` on `Text`), padding/height built in. Clickable via `Modifier.clickable`. |
| `supportingContent = { Text(x) }` vs `{ x }` | A slot must *draw*: a lambda that only returns a string compiles (the value is dropped to `Unit`) and shows nothing. |
| `Box { TextButton(onClick = { expanded = true }) { }; DropdownMenu(expanded, onDismissRequest = { expanded = false }) { DropdownMenuItem(text = { Text(..) }, onClick = { }) } }` | Popup menu. It opens next to its **parent**, so the button and the menu share one `Box`. `onDismissRequest` = tap outside. |

### Palette (`androidx.palette:palette-ktx`)
| Name | Meaning |
|---|---|
| `Palette.from(bitmap).generate()` | Group the image's colors into swatches. Synchronous CPU work → `withContext(Dispatchers.Default)`. Takes an Android `Bitmap`. |
| `vibrantSwatch`, `dominantSwatch`, `mutedSwatch` | Brightest saturated / most common / subdued color, each `Swatch?` (dark or grey covers may have no vibrant). `swatch.rgb` = ARGB `Int`. |

### Coil 3 (`io.coil-kt.coil3`, images)
| Name | Meaning |
|---|---|
| `AsyncImage(model, contentDescription, contentScale, onLoading/onSuccess/onError = { }, modifier)` | Loads and draws `model` (File, Uri, URL, our `TrackArtwork`); draws nothing while loading / on error, so the three callbacks are how a cell can show a spinner, a picture or a "missing" mark. Size comes from the layout. |
| `setSingletonImageLoaderFactory { ctx -> ImageLoader.Builder(ctx).components { add(...) }.crossfade(true).build() }` | One app-wide loader (shared cache), set at the top of `setContent`. A disk cache is included by default (`diskCacheLazy ?: lazy { singletonDiskCache() }`), so network images survive a restart. |
| `Fetcher` + `Fetcher.Factory<T>` | "How to get an image for data of type T"; Coil picks the factory by the model's type. `fetch()` runs off the main thread. |
| `ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource)` | Fetcher's answer; `isSampled` = decoded smaller, so a small cached copy isn't served where a big one is needed. |
| `Keyer<T>` | Memory cache key for a custom type; without one the type isn't memory-cached. |
| `options.size.width.pxOrElse { 512 }` | Requested size as `Int`; `Dimension` may be `Undefined`. |
| `context.imageLoader.execute(ImageRequest.Builder(ctx).data(m).size(px).allowHardware(false).build())` | Load without drawing (suspend); `(result as? SuccessResult)?.image?.toBitmap()`. `allowHardware(false)` when pixels are read (Palette). |
| `OkHttpNetworkFetcherFactory(callFactory = { httpClient })` | `coil-network-okhttp`: http(s) images through our OkHttp client; disk cache on by default. |

## 10. Media3 (playback)

| Name | Meaning |
|---|---|
| `Player` | Common interface of `ExoPlayer` and `MediaController`. |
| `ExoPlayer.Builder(ctx).setAudioAttributes(a, true).setHandleAudioBecomingNoisy(true).build()` | Actual player; handles audio focus and headphone unplug. |
| `AudioAttributes` + `C.USAGE_MEDIA`, `C.AUDIO_CONTENT_TYPE_MUSIC` | Tell the system this is music. |
| `MediaItem.Builder().setUri().setMediaId().build()` | One queue entry; `mediaId` = our MediaStore id as text. |
| `setMediaItems(items, index, posMs)`, `prepare()`, `play()`, `pause()`, `stop()`, `release()` | Queue and transport control. |
| `seekTo(ms)`, `seekToNextMediaItem()`, `seekToPreviousMediaItem()` | Seeking. |
| `isPlaying`, `currentPosition`, `duration`, `currentMediaItem`, `currentMediaItemIndex`, `mediaItemCount`, `getMediaItemAt(i)`, `clearMediaItems()` | Player state / queue access. |
| `moveMediaItem(from, to)` | Move an item inside the queue; the current track keeps playing. With shuffle on, the moved item gets a new random shuffle spot. |
| `shuffleModeEnabled`, `repeatMode` (`REPEAT_MODE_OFF/ALL/ONE`) | Modes. |
| `C.TIME_UNSET` | Negative "unknown" duration before prepare. |
| `Player.Listener` | `onIsPlayingChanged`, `onMediaItemTransition`, `onShuffleModeEnabledChanged`, `onRepeatModeChanged`, `onTimelineChanged` (queue set/added/removed/moved). |
| Changing the queue inside a listener callback | Don't: events raised during dispatch are queued, `MediaSession` sees a half-updated state and crashes. Defer with `Handler.post { }`. |
| `addMediaItems(index, items)`, `addMediaItems(items)`, `removeMediaItems(from, to)` | Insert at a position / at the end, remove `[from, to)`. Empty lists and ranges are fine. |
| `seekToDefaultPosition(index)` | Jump to another queue item, from its start. |
| `C.INDEX_UNSET` | `-1`: "no index given". |
| `player.setShuffleOrder(ShuffleOrder.UnshuffledShuffleOrder(0))` | ExoPlayer-only: shuffle mode plays in list order (we reorder the queue ourselves). |
| `MediaItem.localConfiguration` | URI etc.; present in the service's player, stripped on the `MediaController` side. |
| `Callback.onSetMediaItems(session, controller, items, startIndex, startPositionMs)` | Runs when a controller calls `setMediaItems`, **before** the player gets the items; return other items/index via `super.onSetMediaItems(...)` or `Futures.immediateFuture(MediaItemsWithStartPosition(items, index, posMs))`. |
| `MediaSessionService` | Foreground service base that shows the media notification; `onGetSession`. |
| `MediaSession.Builder(ctx, player).setCallback().setMediaButtonPreferences().setSessionActivity().build()` | Makes the player controllable from outside (notification, Bluetooth, our UI). |
| `MediaSession.Callback` | `onConnect` (allowed commands), `onCustomCommand`. |
| `ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(...)` | Allowed commands + our own. |
| `SessionCommand("ACTION_STOP", Bundle.EMPTY)`, `customAction` | Custom command and its name. |
| `CommandButton.Builder(ICON_STOP).setDisplayName().setSessionCommand()` | Extra notification button. |
| `SessionResult(RESULT_SUCCESS)` | Result of a custom command. |
| `exoPlayer.pauseAtEndOfMediaItems = true` | ExoPlayer-only: pause at the end of the current item instead of moving on; a later `play()` moves to the next item (seek first to replay). Not on `Player`/`MediaController` → set via a custom command. |
| `controller.sendCustomCommand(SessionCommand(name, Bundle.EMPTY), bundleOf("enabled" to true))` | Send our own command with arguments; the service reads `args.getBoolean(...)` in `onCustomCommand`. The command must be added in `onConnect`, or the session rejects it. `bundleOf` from `androidx.core.os`; `"a" to b` = `Pair`. |
| `SessionToken(ctx, ComponentName)` | Address of the session for a controller. |
| `MediaController.Builder(ctx, token).buildAsync()` | Connect UI to the service → `ListenableFuture`. |
| `MediaController.releaseFuture(future)` | Disconnect. |
| `@OptIn(UnstableApi::class)` | Allow APIs marked unstable. |
| `BitmapLoader`: `loadBitmap(uri)`, `decodeBitmap(bytes)`, `loadBitmapFromMetadata(md)` | Artwork for the notification; the default `loadBitmapFromMetadata` tries `artworkData` before `artworkUri`. `DataSourceBitmapLoader(ctx)` = standard (files, http). |
| `MediaSession.Builder.setBitmapLoader(CacheBitmapLoader(loader))` | Own loader; `CacheBitmapLoader` remembers the last bitmap (notification updates are frequent). |
| `@UnstableApi` vs `@OptIn(UnstableApi::class)` on a class | The first spreads the requirement to every user of the class, the second accepts it here only. |

### Guava (comes with Media3)
| Name | Meaning |
|---|---|
| `ListenableFuture` | Future with completion callback (`Task`). `addListener(cb, executor)`, `get()`. |
| `MoreExecutors.directExecutor()` | Run callback on the completing thread. |
| `Futures.immediateFuture(x)` | Already-completed future. |
| `ImmutableList.of(...)` | Immutable list. |
| `MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())` | Background thread whose `submit<T> { }` returns a `ListenableFuture` (`Task.Run`); `shutdown()` when done. |

### OkHttp (HTTP, `okhttp3`)
| Name | Meaning |
|---|---|
| `OkHttpClient()` | HTTP client; holds a thread and connection pool, so one per app (`by lazy`). |
| `OkHttpClient.Builder().dispatcher(Dispatcher().apply { maxRequestsPerHost = 15 })` | Default is **5 concurrent requests per host** — the cap on a grid of covers, since every thumbnail's first hop shares one host. Applies to async calls (`enqueue`) only; a blocking `execute()` is not limited. |
| `.connectionPool(ConnectionPool(maxIdleConnections = 16, keepAliveDuration = 5, TimeUnit.MINUTES))` | How many idle connections survive for reuse (default 5): with several hosts in a redirect chain they would be evicted and each request would repeat the TLS handshake. |
| `Call.await()` (Coil's fetcher) | Suspending wrapper around `enqueue`, so image loading goes through the `Dispatcher` and its per-host limit. |
| `"https://x/api/get".toHttpUrl().newBuilder()` | URL builder (`import okhttp3.HttpUrl.Companion.toHttpUrl`). |
| `.addQueryParameter(name, value)` | Adds `?name=value`, escaping spaces and `&` itself; never glue the string by hand. Optional parameter: keep the builder in a `val`, add inside `if`, `.build()` after. |
| `Request.Builder().url(url).header("User-Agent", ua).build()` | Request description (GET by default). |
| `client.newCall(request).execute()` | Run it, **blocking** → inside `withContext(Dispatchers.IO)`. Not cancelled when the coroutine is. |
| `.execute().use { response -> }` | `Response` holds a connection: `use` closes it and returns it to the pool (`using`). |
| `response.code`, `response.isSuccessful` | HTTP status / 200–299. 404 is a normal answer, not a failure. |
| `response.body.string()` | Body as text; non-null in OkHttp 5, can be read once. |
| `IOException` | No network, timeout, DNS failure. |

## 11. Room 3 (database, `androidx.room3`)

| Name | Meaning |
|---|---|
| `@Entity(tableName = "x") data class` | One table; each property = column. |
| `@PrimaryKey` | Unique key column; duplicates are rejected. |
| `@Dao interface` | Database access functions; Room generates the implementation. |
| `@Query("SELECT ... WHERE id = :id")` | SQL for the function below it; `:id` = function parameter. Checked at build time. |
| `@Insert(onConflict = OnConflictStrategy.IGNORE)` | Insert a row; IGNORE = skip if the key exists. |
| `@Upsert suspend fun set(row)` | Insert, or update the existing row with the same primary key (SQL `INSERT ... ON CONFLICT DO UPDATE`). |
| `@Insert(IGNORE)` + `UPDATE` in one `@Transaction` | Partial upsert: write **one** column of a row that may not exist yet. A plain `@Upsert` would replace the whole row and wipe the other columns (`TrackReleaseInfoDao.setMbid`). |
| `AutoMigration(from, to)` with a new column | Generates `ALTER TABLE ... ADD COLUMN`. Works for a nullable column (or one with `defaultValue`); a `NOT NULL` column without a default cannot be auto-migrated. |
| `app/schemas/<db>/N.json` | Exported schema of version N; needed to generate the migration into N+1, so it goes into git with the code. |
| DAO write without `suspend` | Room generates a blocking call; on the main thread it throws. Writes are `suspend`, so `setQueryCoroutineContext(IO)` moves them off the main thread. |
| `@Insert suspend fun x(row): Long` | Returns the new row id. |
| `@Insert(onConflict = IGNORE)` returning `Long` | `-1` if the row was skipped because the key exists. |
| `@PrimaryKey(autoGenerate = true) val id: Long = 0` | Database assigns the id on insert; `0` is a placeholder. |
| `@Entity(primaryKeys = ["a", "b"])` | Composite key: the pair must be unique. |
| `ForeignKey(entity, parentColumns, childColumns, onDelete = ForeignKey.CASCADE)` | Link to another table; deleting the parent deletes child rows. |
| `@Transaction` on a DAO function with a body | Several queries run as one atomic step. |
| `COALESCE(a, b)` (SQL) | First non-null value. `COALESCE(MAX(position), -1) + 1` → next position at the end; `COALESCE(MIN(position), 1) - 1` → position above the top (negatives are fine). Both give 0 for an empty table. |
| `ORDER BY position, addedAt DESC` (SQL) | Sort by the first column; equal values are sorted by the second (`DESC` = newest first). |
| `@ColumnInfo(defaultValue = "0")` | SQL `DEFAULT` for the column; needed when adding a non-null column to an existing table (rows that already exist get it). The Kotlin `= 0` only applies to new objects. |
| `@ColumnInfo(name = "filename") val fileName` | Column name differs from the Kotlin name (EF `[Column]`); keeps the schema when only the Kotlin name changes. |
| `WHERE trackId IN (:ids)` with `ids: List<Long>` | Room expands the list into `IN (1, 2, 3)`. |
| DAO function without `suspend` | Runs on the caller's thread: from the main thread Room throws "Cannot access database on the main thread". |
| `UPDATE t SET col = :v WHERE ...` in `@Query` | Write query; `suspend fun` returning nothing. |
| `@Database(entities = [...], version = 2, autoMigrations = [AutoMigration(from = 1, to = 2)])` | Database class: `abstract class X : RoomDatabase()`, `abstract fun xDao()`. Bump `version` on schema change; `AutoMigration` diffs the exported JSON schemas (both must exist). Keep **all** steps in the list (`1→2`, `2→3`, ...): an old install is upgraded step by step. |
| `Room.databaseBuilder<X>(context, name)` | Create the database; `.setDriver(BundledSQLiteDriver())`, `.setQueryCoroutineContext(Dispatchers.IO)`, `.build()`. |
| `room3 { schemaDirectory(...) }` | Export table layout to JSON (commit it; used for migrations). |
| Function returning `Flow<T>` | Observable query, not `suspend`. One-off reads/writes are `suspend`. |

### kotlinx.serialization (JSON)
| Name | Meaning |
|---|---|
| `@Serializable data class X(...)` | Compiler plugin generates conversion to/from JSON for this class. |
| `Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }` | Configured instance. **By default a field equal to its default value is not written**; `ignoreUnknownKeys` = don't fail on fields from a newer format. |
| `json.encodeToString(obj)` / `json.decodeFromString<X>(text)` | Object → JSON text / back. |
| `json.decodeFromString<List<X>>(text)` | JSON array → list. Works because `decodeFromString` is `inline` with `reified T`: the type survives to runtime (normal generics are erased). |
| Decoding only | Of the `Json` settings only `ignoreUnknownKeys` matters when reading; `encodeDefaults`/`prettyPrint` are for writing. Separate instance per format (`backupJson`, `lyricsJson`). |
| `import kotlinx.serialization.json.Json` | `Json` is in its own package (JSON is one of several formats). |
| `@SerialName("release-groups") val releaseGroups` | JSON key differs from the Kotlin name (dashes aren't allowed), like C# `[JsonPropertyName]`. Works on `private` classes too. |
| New field with a default (`val lyrics: List<X> = emptyList()`) | Compatible both ways: old files read it as the default, older readers with `ignoreUnknownKeys` skip it. No format version bump needed. |

## 12. Gradle

| Name | Meaning |
|---|---|
| `gradle/libs.versions.toml` | Version catalog: `[versions]` and `[libraries]` aliases, used as `libs.xxx` in build files. |
| `app/build.gradle.kts` | App module build script; `dependencies { implementation(...) }`. |
| `platform(libs.androidx.compose.bom)` | Compose BOM: supplies one matching set of versions, so Compose libraries are listed without versions. Never remove it. |
| Gradle sync | Android Studio re-reads build files (elephant icon / "Sync Now"). Needed after every build file change: Gradle in the terminal may build fine while the IDE still shows "Unresolved reference". |
| `versionName` / `versionCode` | Version string for people ("0.2.0-dev") / integer Android compares to decide if an APK is newer (bump on release). |
| `buildFeatures { buildConfig = true }` | Generate `BuildConfig` (`VERSION_NAME`, `VERSION_CODE`, `DEBUG`) in the app package at build time; off by default in new AGP. Red in the IDE until Make Project (Ctrl+F9). |
| `group:artifact:version` | Maven coordinate; group becomes the folder path on the repository (`androidx.room3` → `androidx/room3/`). |
| `[plugins]` + `alias(libs.plugins.x)` | Gradle plugin from the catalog; `apply false` in the root file, applied in `app`. |
| KSP, `ksp(libs.x)` | Kotlin Symbol Processing: generates code from annotations at build time (Room). |
| `org.jetbrains.kotlin.plugin.serialization` | kotlinx.serialization compiler plugin; `version.ref = "kotlin"` (must match Kotlin, like `kotlin-compose`). |
| Source sets `src/main`, `src/test`, `src/androidTest` | App code (APK) / unit tests on the JVM on the computer / instrumented tests on a device. `testImplementation` libraries (JUnit) are visible only in `src/test`. |
| `./gradlew :app:testDebugUnitTest` | Run unit tests from the terminal; in the IDE — green triangle next to the class. |
| `@Test`, `assertEquals(expected, actual)` | JUnit 4: a test function / check; expected first, or the failure message is misleading. `data class` equality allows comparing whole lists. |
| `assertEquals(193.5, x, 0.0)` | `Double` needs a third argument, the allowed difference (delta); `0.0` = exact. `assertNull`, `assertTrue` for the rest. |
| `x = { module = "group:artifact" }` or `{ group = "…", name = "…" }` | Two ways to write a catalog library; `module` without `:artifact` → "Invalid module notation". |
| Version conflict | Two dependencies want different versions of one library → Gradle takes the **newest** (a new library can silently raise Compose). `./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency x` shows why. |
| `compileSdk { version = release(37) { minorApiLevel = 1 } }` | Compile against a minor SDK release (37.1); compile-time APIs only, `targetSdk` unchanged. Install the platform in SDK Manager. |
| AAR metadata check | Libraries can demand a minimal `compileSdk`; checked on `assembleDebug`, not on `compileDebugKotlin`. |

## 13. Project code

| File | Item | Purpose |
|---|---|---|
| `Track.kt` | `data class Track(id, uri, title, artist?, album?, duration, relativePath, fileName, customArtwork: File? = null, albumArtist: String? = null, genre: String? = null)` | One song from MediaStore; `relativePath` + `fileName` identify the file across devices; `customArtwork` filled by `withCustomArtwork`. |
| | `List<Track>.withCustomArtwork(rows, dir)`, `Track.artworkModel(): Any`, `List<Track>.sameAlbum(track)` | Custom covers applied to the library / what Coil loads (custom file ?: `TrackArtwork(uri)`) / same album + artist (blank album → the track only). |
| | `Track.toMediaItem()` | `MediaItem` with uri, `mediaId` and `MediaMetadata` (title/artist/album); used by `playQueue` and the service. |
| | `Track.withOverride(o?)`, `List<Track>.withOverrides(overrides)` | Apply user tag corrections (null field = file tag); the list version returns the same list when there are none. Used by `AppScaffold` and `PlaybackService`. |
| `TrackOverrideEntity.kt` | `TrackOverrideEntity(trackId, title?, artist?, album?, albumArtist? = null, genre? = null)` | Row of `track_overrides`: tag corrections, file untouched. |
| | `buildOverride(original, title, artist, album, albumArtist, genre): TrackOverrideEntity?`, private `normalized` | Field values → row; blank / equal to the file tag = `null`, nothing differs = `null` (no row). |
| `TrackOverrideDao.kt` | `observeAll(): Flow`, `get(trackId)`, `set` (`@Upsert`), `getAll()`, `insertIfAbsent(): Long`, `remove(trackId)` | Tag correction queries. |
| `EditTagsDialog.kt` | `EditTagsDialog(original, current, hasOverride, albumSize, onSave(override, tagsChanged, cover?), onDismiss)` | "Edit tags & cover": thumbnail + ✕, "From phone" (Photo Picker), "MusicBrainz" (`CoverSearchDialog`), "Apply to whole album"; Title/Artist/Album fields (file tag as placeholder). Save (nothing changed → close), Reset (tags only), Cancel. |
| | `data class CoverEdit(uri?, wholeAlbum, releaseGroupMbid? = null)` | Cover change applied on Save; `uri == null` = remove the custom cover; the mbid is stored for "Fill from MusicBrainz" and for spreading the cover over the release. |
| `CustomArtworkEntity.kt` | `CustomArtworkEntity(trackId, fileName)` | Row of `custom_artwork` (column `filename`): user-picked cover file name. |
| `CustomArtworkDao.kt` | `observeAll(): Flow`, `setAll(rows)` (`@Upsert`), `remove(trackId)`, `removeAll(ids)`, `countByFile(name)` | Custom cover queries. |
| `ArtworkStorage.kt` | `object ArtworkStorage`: `dir(context)`, `save(context, uri): String`, `deleteIfUnused(context, dao, name)` | Cover files in `filesDir/artwork` under UUID names; `save` copies a `content://` uri or downloads `http(s)`. |
| `CoverSearchDialog.kt` | `CoverSearchDialog(initialAlbum, initialArtist, onPick, onDismiss)`, private `CoverCandidateCell` | MusicBrainz search: album/artist fields, auto-search, grid of Cover Art Archive thumbnails (clickable once loaded). |
| `TrackLoader.kt` | `suspend loadTracks(context): List<Track>` | Query MediaStore for music, on IO by itself. |
| `TrackInfoDialog.kt` | `TrackInfoDialog(track, info?, fetching, onFetch, onDismiss)`, private `InfoRow(label, value?)` | Read-only window by long press: file tags, MusicBrainz fields, "Fill from MusicBrainz"; an em dash marks a missing value. |
| `TrackReleaseInfoEntity.kt` | `TrackReleaseInfoEntity(trackId, releaseGroupMbid?, date?, country?, label?, primaryType?)`, `TrackReleaseInfoDao` | Row of `track_release_info`; `setMbid` = `@Insert(IGNORE)` + `UPDATE` in a `@Transaction`, so a cover pick does not wipe fetched fields. |
| `LrcLibLyricsEntity.kt` | `LrcLibLyricsEntity(trackId, title, artist?, album?, durationSec, plain?, synced?, instrumental, fetchedAt)` | Row of `lrclib_lyrics`: a downloaded answer plus the tags it was fetched with. |
| | `LyricsTags`, `Track.lyricsTags()`, `matches(tags)`, `toLyricsResult()`, `isStaleNotFound(now)`, `LyricsResult.toCacheEntity(tags, now)`, `NOT_FOUND_RETRY_MS` | Pure rules of the lyrics table: a row is valid while its tags match, NotFound is retried after 30 days, `Error` / `Loading` are never stored (`null`). |
| `LrcLibLyricsDao.kt` | `get(trackId)`, `set` (`@Upsert`), `remove(trackId)`, `clear()` | Offline lyrics queries; no `Flow` — read inside `loadLyrics`, not from composition. |
| `Lyrics.kt` | `suspend loadLyrics(track, userLyricsDao, cacheDao, refresh = false)` | The whole chain: memory → `user_lyrics` → stored row → LRCLIB → store. Not wrapped in `withContext`: the memory cache belongs to the main thread. |
| `MusicBrainz.kt` | `fetchReleaseInfo(mbid)` → `ReleaseInfoResult`, `fetchReleaseTrackTitles(mbid)` → `TrackTitlesResult`, `parseReleaseTrackTitles(body)`, `titleKey(title)` | Release details (two gated requests) and the release's track list; `titleKey` compares titles ignoring case and punctuation. |
| `Tabs.kt` | `enum class Tab(label, icon)` | `QUEUE`, `NOW_PLAYING`, `PLAYLISTS`, `STORAGE`, `DOWNLOADER`; icon = `R.drawable.ic_*`. |
| `MainActivity.kt` | `MainActivity` | Entry point; Coil singleton (`TrackArtworkKeyer`, `TrackArtworkFetcher.Factory`, `OkHttpNetworkFetcherFactory`, crossfade), `rememberThemeSettings()` + `YorozuyaTheme(theme, mode, amoled) { AppScaffold(themeSettings) }`. |
| | `AppScaffold(themeSettings)` | Root UI: `rawTracks` + `overrides` + `customArtwork` (Flows) → `allTracks` (tag corrections + custom covers), `tracksById`, `rawTracksById`, `editTagsTrackId` + `EditTagsDialog` + `onEditSave` (tags if changed, cover via `ArtworkStorage`), `fetching` + `lyricsReload` + `onFetchAll(track)`, tabs, `showSettings` (settings screen instead of the tab), `lyricsEditorTrackId` (`rememberSaveable`) → `lyricsEditorTrack` (editor instead of everything, bottom bar hidden), `showLyrics` (hoisted from the Now screen), permission, `allTracks`, `player`, `listState` + auto-scroll effect (also for `detailListState`), `library`, filtered `tracks`, snackbar + `showMessage`, `favoriteIds`, `toggleFavorite(id)`, `actionTrack` + `TrackActionsDialog`, `playlists`, `countsById` / `favoritesCount` (only tracks in the library), `openedList`, `openedTracks`, `queueTracks` (real queue), `queueTabSource` + `queueSourceTracks` + `queueTabTracks` + `queueSources` (Queue tab dropdown), `importLauncher` / `exportLauncher` (used by Settings → Backup), `lyricsFolder` + `folderLauncher` / `releaseFolder` / `clearLyricsFolder` / `lyricsFolderName` (Settings → Lyrics), `libraryStats`, `libraryLoaded`, `lyricsOffset` + `onLyricsOffsetChange` (current track's offset from Room), `userLyricsDao` + `onLyricsSave` (✓ of the editor: user lyrics row, cache, offset reset), editor `initialText` with the offset baked in; `bottomBar` = mini player + `NavigationBar`. |
| `QueueScreen.kt` | `QueueScreen(player, tracks, source, sources, onSourceChange, hasPermission, libraryLoaded, filterHidesAll, onResetFilter, listState, showMessage, onTrackLongClick, onSettingsClick)` | Queue tab: gear + list dropdown + shuffle/repeat buttons, the chosen list (real queue if it's playing, dimmed if not) or a state: no permission / loading / `EmptyHint`. Auto-scroll lives in `AppScaffold`. |
| | `EmptyHint(text, modifier, actionLabel?, onAction)` | Private: centered message with an optional text button. |
| `QueueSource.kt` | `sealed interface QueueSource { Library, Favorites, Playlist(id) }` | Which list the queue was started from / is picked in the Queue dropdown. |
| | `QueueSource.toPrefString()`, `queueSourceFromPrefString(text)` | `"library"` / `"favorites"` / `"playlist:42"` for prefs; `null` for broken text. |
| `MainActivity.kt` | `Placeholder(name)` | Stub screen for unfinished tabs ("Get"). |
| `SettingsScreen.kt` | `SettingsScreen(onBack, onImport, onExport, themeSettings, stats, lyricsFolderName, onPickLyricsFolder, onClearLyricsFolder, modifier)` | Settings over the tab content: back arrow + title, scrolling sections (Appearance, Lyrics, Backup, Library, About), `BackHandler`. |
| | `LyricsSettings(lyricsFolderName, onPickFolder, onClearFolder, onClearCache)` | "Lyrics folder" row (name / "Not set", tap = pick, clear button only when set) and "Clear lyrics cache" (empties `lrclib_lyrics` and `LyricsCache`). |
| | `SettingsSection(title) { content }` | One section: colored title + `ColumnScope` slot. |
| | `data class LibraryStats(tracks, filteredTracks, folders, totalDurationMs, playlists, favorites)` | Numbers for Settings → Library, computed in `AppScaffold` (`libraryStats`). |
| | `BackupSettings(onImport, onExport)` | Import/export rows; only report the tap, launchers live in `AppScaffold`. |
| | `LibrarySettings(stats)` | One `ListItem` per number; "After folder filter" only when the filter hides something. |
| | `AboutSettings()`, `REPO_URL` | Version (`BuildConfig.VERSION_NAME`, tap copies it), repository link (`LocalUriHandler`). |
| `TrackList.kt` | `TrackList(tracks, currentTrackId, isPlaying, listState, onTrackClick, onTrackLongClick?, bottomPadding)` | Scrollable track list; `bottomPadding` is unused now. |
| | `TrackRow(track, isCurrent, isPlaying, onClick, onLongClick?, dragHandle?)` | One row: cover + title/artist (+ optional drag handle at the end); tap + long press. |
| | `LazyListState.centerOn(index, animate)` | Scroll so the item is centered; no-op if fully visible. Used for Queue and the opened playlist. |
| `ReorderableTrackList.kt` | `ReorderableTrackList(tracks, currentTrackId, isPlaying, listState, onTrackClick, onTrackLongClick, onMove, onDragEnd)` | Track list with drag handles; reports moves, owns no order itself. |
| `NowPlayingBar.kt` | `NowPlayingBar(track, isPlaying, onPlayPauseClick, onPreviousClick, onNextClick, onClick, player)` | Mini player in `bottomBar`: thin progress line, cover, title, prev/play/next icons; tap opens "Now". Hidden on the "Now" tab. |
| | `formatTime(ms)` | `83500` → `"1:23"`. |
| | `formatTotalDuration(ms)` | `"45 min"`, `"12 h 5 min"`, `"2 d 3 h"` for the whole library. |
| `SeekBar.kt` | `PlayerSeekBar(player, modifier)` | Slider + monospace time labels with own drag state; "Now" tab only. |
| `NowPlayingScreen.kt` | `NowPlayingScreen(player, track?, showMessage, isFavorite, onToggleFavorite, offsetMs, onOffsetChange, onEditLyrics, onEditTags, onShowInfo, loadLyrics, showLyrics, onToggleLyrics, background, fetching, onFetchAll, lyricsReload)` | "Now" tab: `Box` layers background (`NowBackground`: artwork color / blurred artwork / none) → scrim (`surface` at 0.6 alpha) → content. Top row (edit ✏️ + offset `−`/value/`+` in lyrics mode, offset only for synced lyrics, "Fetch all" `ic_sync` / spinner, lyrics toggle), Color background via `animateColorAsState`, `fastPolling` on while lyrics are shown (`DisposableEffect`), cover or `LyricsView` (`showLyrics`, tap the cover or the button), info, ♡ + shuffle/repeat row, slider, prev/play/next. Lyrics via `produceState` (keys: id, tags, `lyricsReload`): `LyricsCache` → `loadUserLyrics` (Room) → `fetchLyrics`. |
| | `LyricsView(lyrics, positionMs: () -> Long, offsetMs, onSeek, modifier)` | Synced: `LazyColumn` of lines, current one (`derivedStateOf` + `indexOfLast` over `timeMs + offsetMs`) bold/primary, auto-scrolled to a third of the height (paused while dragged and 3 s after, `userScrolling`); tap a line → `onSeek(timeMs + offsetMs)`. Plain: scrolling `Box`. Other states: a short message. |
| `Lyrics.kt` | `LrcLibResponse` | `@Serializable` answer of LRCLIB `/api/get` and one item of `/api/search` (`albumName?`, `duration: Double` seconds). |
| | `sealed interface LyricsSearchResult { Success(items), Error(message) }`, `searchLyrics(query)`, `parseSearchResponse(body)` | `/api/search?q=` on IO; empty list = nothing found. Parser is pure, tested in `LyricsSearchTest`. |
| | private `runSearch(url)` | Shared `/api/search` call (editor search + fallback). |
| | `LrcLibResponse.toLyricsResult()` | Instrumental / blank → `NotFound` / `Found(plain?, synced?)`. |
| | `MATCH_TOLERANCE_SEC`, `pickBestMatch(items, durationSec)` | 5 s; result with lyrics within it, synced first, then closest length. Pure, tested. |
| | `sealed interface LyricsResult { Loading, NotFound, Instrumental, Found(plain?, synced?), Error(message) }` | Lyrics state for the screen. |
| | `fetchLyrics(track): LyricsResult` | `suspend`, on IO: exact `/api/get` (only with a non-blank artist; album only if present, duration in seconds); on `NotFound` → `/api/search?track_name&artist_name` + `pickBestMatch`. |
| | `object LyricsCache { get(id), put(id, result), remove(id) }` | In-memory cache by track id; `Error`/`Loading` are not stored. Main thread only. |
| | `lyricsJson` | Private `Json` for LRCLIB (`httpClient`, `appRequest` are in `Http.kt`). |
| | `data class LyricLine(timeMs, text)` | One synced line; empty `text` = pause. |
| | `parseLrcLine(line): LyricLine?` | One `[mm:ss.xx] text` line via `LRC_LINE` regex; `null` without a timestamp; fraction padded to ms. |
| | `parseSyncedLyrics(synced): List<LyricLine>` | `lines().mapNotNull(::parseLrcLine)`; untagged lines dropped. |
| `src/test/.../LyricsParserTest.kt` | `LyricsParserTest` | JUnit tests for `parseSyncedLyrics`. |
| `LyricsEditorModel.kt` | `data class EditorLine(timeMs: Long?, text)` | Editor line; `null` = not stamped, empty text = pause. |
| | `formatLrcTime(ms)`, `textToEditorLines(text)`, `editorLinesToText(lines)`, `List<EditorLine>.withTime(index, ms)` | `"mm:ss.cc"` / text → lines (metadata and trailing blanks dropped) / lines → text / copy with one line stamped. |
| | `enum TagField(label)`, `TagChange(field, old?, new)`, `tagChanges(title, artist, album, item)` | Tags of an LRCLIB result that differ from the track's (trimmed, blank skipped). |
| | `buildLrcFile(title, artist, album, text)` | Exported `.lrc` text: `[ti:]` + `[ar:]`/`[al:]` if not blank + normalized editor text. |
| | `List<EditorLine>.shifted(deltaMs)`, `editorTextToFound(text): LyricsResult.Found?` | Shift all stamped lines (clamped at 0; offset baking) / editor text → what to save (`null` = empty, `synced` if any stamp, else `plain`). |
| `src/test/.../LyricsEditorModelTest.kt` | `LyricsEditorModelTest` | JUnit tests for the editor model, incl. the text round trip, and `tagChanges`. |
| `LyricsEditorScreen.kt` | `LyricsEditorScreen(track, initialText, player, showMessage, lyricsFolderUri, onSave, onApplyTags, onClose, modifier)` | Editor over the tabs: ✕ · Plain/Synced · ✓ (`onSave(text)`), `imePadding()` on the root. `replaceText` (new text + reset indexes), `requestClose` (✕ / back: "Discard changes?" if `text != initialText`), `requestSave` (✓: warning when synced lyrics have unstamped lines, "Stamp them" → first one), `lrcImportLauncher` (`OpenDocument`, ≤ `MAX_LRC_BYTES`), `writeLrc(uri)` (shared write), `exportLrc()` (lyrics folder set → find/create `song.lrc` and overwrite; else / no access → `lrcExportLauncher` = `CreateDocument`, name = audio file + `.lrc`), `showSearch`. "Use tags from LRCLIB?" after a search pick with differing tags (`pendingTagChanges`, Replace → `onApplyTags`). Plain bottom row: search · paste · open `.lrc` · save `.lrc` · clear. State: `text` (single source, `rememberSaveable`) → `lines = remember(text)`, `tab`, `started` / `active`, `activeIndex`, `listState`. Effects: `fastPolling` while open, pause at end while `started`, scroll to `activeIndex`. Plain = `OutlinedTextField`, Synced = `LazyColumn` of cards + player bar. |
| | `EditorLineCard(line, isTarget, active, onSelect, onStamp, onPlay)` | Private: stopwatch + time, text, ▶ from this line; primary border on the target line. |
| | `EditorPlayerBar(player, active, onStart)` | Private: seek bar (while active), ⏪ ∓5 s ⏩, ▶ starts the session / play-pause / replays from 0 at the end. |
| `LyricsSearchDialog.kt` | `LyricsSearchDialog(initialQuery, trackDurationMs, onPick(lyrics, item), onDismiss)` | LRCLIB search dialog: query field (🔍 + keyboard Search), searches on open, cancels the previous `searchJob`, loading / error / "No results" / list. |
| | `SearchResultRow(item, trackDurationMs, onPick)` | Private: title + badge, "artist · album · duration"; dimmed if more than `MATCH_TOLERANCE_SEC` off or no lyrics (blank = missing). |
| `src/test/.../LyricsSearchTest.kt` | `LyricsSearchTest` | JUnit tests for `parseSearchResponse` (defaults, empty array, unknown fields) and `pickBestMatch`. |
| `Artwork.kt` | `rememberArtwork(track, sizePx): ImageBitmap?` | Cover for Now as a software bitmap via `imageLoader.execute` (square, blur, Palette); keyed by `artworkModel()`. |
| | `ArtworkThumb(model: Any, size, modifier)` + overload `ArtworkThumb(track, size, modifier)` | Small rounded cover: "♪" under an `AsyncImage`. |
| `TrackArtwork.kt` | `TrackArtwork(uri)`, `TrackArtworkFetcher` (+ `Factory`), `TrackArtworkKeyer` | Coil model + fetcher (`loadThumbnail`) + memory cache key for a track's own cover. |
| | `hasFileArtwork(context, uri): Boolean` | Embedded or `cover.jpg` present? (`runCatching { loadThumbnail(64px) }`). |
| `TrackBitmapLoader.kt` | `TrackBitmapLoader(context, default) : BitmapLoader by default`, `release()` | Notification artwork: custom file → embedded → `loadThumbnail`. |
| `Http.kt` | `httpClient`, `USER_AGENT`, `appRequest(url)` | Shared OkHttp client and request with the app's User-Agent (LRCLIB, MusicBrainz, Coil). |
| `MusicBrainz.kt` | `CoverCandidate(mbid, title, artist, year?, type?, score)`, `CoverSearchResult` (`Success`/`Error`) | One release-group result / search outcome. |
| | `parseReleaseGroups(body)`, `buildReleaseGroupQuery(album, artist?)`, `coverArtUrl(mbid, size)`, `pickAutoCandidates(items)`, `AUTO_COVER_MIN_SCORE` | Pure helpers (tested in `MusicBrainzTest`). |
| | `searchCovers(query): CoverSearchResult` | `/ws/2/release-group?query&fmt=json&limit=12`; 503 → "MusicBrainz is busy". |
| | `rememberArtworkColor(artwork?): Color?` | Palette on `Dispatchers.Default`: `vibrantSwatch ?: dominantSwatch`; `null` while computing / without artwork. |
| `FolderPicker.kt` | `buildFolderList(tracks, includeSubfolders)` | `(path, count)` pairs for the Folders tab. |
| | `FoldersScreen(allTracks, library)` | "Folders" tab: subfolders checkbox + folder checkbox list. |
| `LyricsFolderSettings.kt` | `LyricsFolderSettings(prefs)`: `uri` (`private set`), `update(uri?)`; `rememberLyricsFolderSettings()` | Lyrics folder tree Uri saved in prefs `lyrics`; the grant itself is handled in `AppScaffold`. |
| `LibraryFilter.kt` | `class LibraryFilter(prefs)` | Folder filter state: `selectedPaths`, `includeSubfolders` (both `private set`). |
| | `togglePath(path)`, `toggleSubfolders()` | Change the filter and save to prefs immediately. |
| | `filter(tracks)` | Apply the filter to a track list. |
| | `clear()` | Drop the selection ("Show all songs" on the Queue tab). |
| | `rememberLibraryFilter()` | Create once, keep across recompositions. |
| `PlayerConnection.kt` | `class PlayerState(prefs)` | UI-side playback state: `controller`, `currentTrackId`, `isPlaying`, `shuffleEnabled`, `repeatMode`, `position`, `duration`, `queueIds` (real queue order), `activeSource` (loaded from / saved to prefs `ui_state`), `fastPolling` (set by a screen that needs a precise position). |
| | `playFromStart(trackId): Boolean`, `setPauseAtEnd(enabled)`, `currentPositionNow()` | Lyrics editor: start a track from 0 inside the current queue (`false` if not there) / custom command `CMD_PAUSE_AT_END` to the service / exact `controller.currentPosition`. |
| | `syncFrom(p)` | Copy current state after connecting. |
| | `playQueue(tracks, startIndex, source)` | Replace queue, play, remember and save `activeSource`. |
| | `forgetSource(source)` | If it's the active one: `activeSource = null` and its key removed (deleted playlist). |
| | `playOrToggle(track, queue, source)` | List tap: same track + same source → pause/resume; same source → seek inside the queue; otherwise play the list from it. |
| | `moveInQueue(oldOrder, from, to)` | Mirror a playlist drag onto the live queue, only if the queue is exactly that playlist. |
| | `togglePlayPause()`, `next()`, `previous()`, `seekTo(ms)`, `toggleShuffle()`, `cycleRepeat()` | Controls. |
| | `rememberPlayerState()` | Connect to service, listen, poll position every 500 ms, or 100 ms while `fastPolling`; while paused reads once and stops, `onEvents` keeps position/duration fresh. |
| | `repeatModeName(mode)` | `"Off"` / `"All"` / `"One"` for button text and messages. |
| | `readQueueIds(p)` | Queue → list of MediaStore ids. |
| `PlaybackService.kt` | `PlaybackService : MediaSessionService` | Owns `ExoPlayer` and `MediaSession`, notification, "Close" button. |
| | `saveState()` / `restoreState(player)` | Persist queue, index, position, shuffle, repeat, original order in prefs `playback_state`. `restoreState` runs before `addListener`. |
| | `enableShuffle(p)` / `disableShuffle(p)` | Reorder the real queue / restore `originalOrder`; called via `mainHandler.post` from `onShuffleModeEnabledChanged`. |
| | `replaceAround(p, newOrder, newIndex)` | Make the queue equal to `newOrder` without touching the playing item. |
| | `shuffledWithFirst(items, firstIndex)`, `readItems(p)`, `idsToItems(text)` | Helpers: chosen item first + rest shuffled / queue items / `"12,57"` → items. |
| | `CMD_PAUSE_AT_END`, `ARG_ENABLED` | Public constants of the pause-at-end custom command, shared with `PlayerState`. |
| | `serviceScope`, `syncMetadata()`, `withMetadata(item, byId)` | Queue metadata = library + tag corrections + custom covers: `loadTracks` once, then `combine(overrides, customArtwork).collect` → one `replaceMediaItems` when something differs, `originalOrder` too. First emission fills a restored queue. |
| | queue end | `onPlaybackStateChanged(STATE_ENDED)` → pause + `seekTo(0, 0)` (not during an editor session). |
| | `CallBack` | Session callback: allows and handles `stopCommand` and `pauseAtEndCommand` (sets `player.pauseAtEndOfMediaItems`); `onSetMediaItems` shuffles a new list when shuffle is on. |
| `FavoriteEntity.kt` | `FavoriteEntity(trackId, addedAt, position)` | Row of table `favorites`. |
| `FavoriteDao.kt` | `observeIds()` (by position), `observeIdsNewestFirst()` (unused), `add(fav)`, `remove(id)`, `topPosition()`, `setPosition()`, `getAll()` (for backup), `reorder(ids)` | Favorites queries. |
| `YorozuyaDatabase.kt` | `YorozuyaDatabase.get(context)` | Singleton Room database `yorozuya.db` (version 7). |
| `UserLyricsEntity.kt` | `UserLyricsEntity(trackId, plain?, synced?)` | Row of table `user_lyrics`: lyrics saved from the editor, win over LRCLIB. |
| `UserLyricsDao.kt` | `get(trackId)`, `getAll()` (backup), `set(entity)` (`@Upsert`), `insertIfAbsent(entity): Long` (backup import, `-1` = existed), `remove(trackId)` | User lyrics queries, all `suspend`. |
| `LyricsOffsetEntity.kt` | `LyricsOffsetEntity(trackId, offsetMs)` | Row of table `lyrics_offsets`; no row = offset 0. |
| `LyricsOffsetDao.kt` | `observe(trackId): Flow<Long?>`, `getAll()` (backup), `set(entity)` (`@Upsert`), `insertIfAbsent(entity)` (backup import), `remove(trackId)` | Lyrics offset queries. |
| `PlaylistEntity.kt` | `PlaylistEntity(id, name, createdAt)` | Row of table `playlists`. |
| `PlaylistTrackEntity.kt` | `PlaylistTrackEntity(playlistId, trackId, position)` | Row of table `playlist_tracks`; cascade-deleted with its playlist. |
| `PlaylistDao.kt` | `observePlaylists()`, `createPlaylist()`, `deletePlaylist(id)`, `observeTrackIds(id)`, `topPosition(id)`, `bottomPosition(id)`, `insertTrack(row)`, `addTrack(): Boolean`, `removeTrack()`, `removeTrackEverywhere(trackId)`, `observeAllTracks()`, `rename()`, `getAllPlaylists()`, `getTrackIds(id)`, `setPosition()`, `reorder(id, ids)` | Playlist queries. |
| `PlaylistTarget.kt` | `sealed interface PlaylistTarget { Favorites, Custom(id) }` | Which list is opened on the Playlists tab. |
| `PlaylistsScreen.kt` | `PlaylistsScreen(playlists, favoritesCount, onOpen, onCreate, counts)` | Playlists tab: header (title only, `heightIn(min = 48.dp)`), Favorites + playlists with track counts + "New Playlist" dialog. |
| | `PlaylistNameDialog(title, confirmLabel, initialName, onConfirm, onDismiss)` | Name input dialog, shared by create and rename. |
| `PlaylistDetailScreen.kt` | `PlaylistDetailScreen(title, tracks, player, listState, onBack, onDelete?, onRemoveTrack, onRename?, onReorder?)` | Opened playlist: header with back/rename/delete, reorderable track list, `BackHandler`, long press → remove dialog. |
| `TrackActionsDialog.kt` | `TrackActionsDialog(track, isFavorite, playlists, onToggleFavorite, onAddTo, onEditTags, onInfo, onDelete, onDismiss)` | Long-press menu: favorite toggle, "Edit tags & cover", "Track info", "Add to <playlist>", and "Delete from device" in the error color. |
| `Backup.kt` | `BackupFile`, `BackupTrackRef`, `BackupPlaylist`, `BackupLyrics`, `BackupOffset`, `BackupOverride`, `BACKUP_VERSION`, `backupJson` | Backup file format (JSON) and its `Json` settings. |
| | `Track.toRef()`, `buildBackup(favoriteDao, playlistDao, lyricsDao, offsetDao, overrideDao, tracksById)` | Database → `BackupFile`; ids missing from the library are skipped. `tracksById` = file tags (`rawTracksById`). |
| | `TrackMatcher(library).find(ref)` | Backup entry → current `Track?`: folder + name, then name alone, then tags (unique match only). |
| | `restoreBackup(backup, favoriteDao, playlistDao, lyricsDao, offsetDao, overrideDao, library): RestoreResult(matched, missing, playlists)` | Merge a backup in: favorites on top, same-named playlists extended at the end, lyrics/offsets/tag corrections only where the device has none (inserted lyrics and corrections drop their `LyricsCache` entry). `library` = `rawTracks`. |
| `ui/theme/AppTheme.kt` | `enum AppTheme(label, seed?)`, `enum ThemeMode(label)`, `enum NowBackground(label)` | Palettes (Wallpaper, Silver, Crimson, Forest), light/dark/system, Now tab background (None/Color/Blur). |
| `ui/theme/ThemeSettings.kt` | `ThemeSettings(prefs)`: `theme`, `mode`, `amoled`, `nowBackground`, `updateTheme()`, `updateMode()`, `toggleAmoled()`, `updateNowBackground()`; `rememberThemeSettings()` | Theme choice saved in prefs `theme`. |
| `ui/theme/AppearanceSettings.kt` | `AppearanceSettings(settings)` | Theme/mode/Now background/AMOLED picker; content of Settings → Appearance. |
| `ui/theme/Type.kt` | `SpaceGroteskFamily`, `BogleFamily`, `JetBrainsMonoFamily`, `Typography` | Fonts: Bogle for display/headline, Space Grotesk for the rest, JetBrains Mono for time labels. |
| Prefs `playback_state` | `queue`, `index`, `position`, `shuffle`, `repeat`, `original` (ids before shuffle, empty when off) | Written by `PlaybackService`. |
| Prefs `library` | `paths` (string set), `subfolders` (bool) | Folder filter, read/written by `LibraryFilter`. |
| Prefs `theme` | `theme`, `mode`, `nowBackground` (enum names), `amoled` (bool) | Written by `ThemeSettings`. |
| Prefs `lyrics` | `uri` (tree Uri string) | Written by `LyricsFolderSettings`. |
| Prefs `ui_state` | `active_source` (`QueueSource.toPrefString()`) | Written by `PlayerState`. |
