# Binary Dumper Function

## Description

Writes an annotated Java object graph back to a binary `OutputStream` using the same
annotations that drive loading. `OutputStreamBuilder` implements the `DumpBuilder` interface
(`void dump(Object obj) throws FieldWriteException`) and mirrors the loader's field order, so a
structure read with the loader can be written back in the same layout.

## Key Features

- Field order taken from `FieldOrder` via the shared `FieldsBuilder`.
- Numeric fields: `byte`/`Byte`, `short`/`Short`, `int`/`Integer` and `long`/`Long` are written
  with `DataOutput.writeByte`, `writeShort`, `writeInt`, `writeLong` (dispatched from
  `OutputStreamBuilder.writeNumber(Field f)`).
- Big-endian by default; a `short`/`Short`, `int`/`Integer` or `long`/`Long` field annotated with
  `LittleEndian` is written with its bytes reversed (`Short.reverseBytes`,
  `Integer.reverseBytes`, `Long.reverseBytes`) before `writeShort`/`writeInt`/`writeLong`.
  The same applies element-wise to every numeric container annotated with `LittleEndian`
  (issue 09): `short[]`/`int[]`/`long[]` fields, boxed numeric arrays (`Short[]`,
  `Integer[]`, `Long[]`), numeric `List` elements and numeric `Map` keys/values, sized and
  until-EOF containers alike.
- `String` fields are written as ISO-8859-1 bytes (a strict `CharsetEncoder` with
  `CodingErrorAction.REPORT`, never the platform default charset), followed by the
  terminator byte the loader expects: the `StringTerminator.value()` when the field
  carries that annotation, the default `0` otherwise; a `ContainerSize` string field is
  written as-is, without a terminator, and its encoded byte length is verified against the
  declared size before the first byte is written (issue 14). String representability
  (issue 13): a string that
  has no ISO-8859-1 representation (a character above U+00FF) or whose ENCODED bytes
  contain the active terminator byte is rejected with a `FieldWriteException` naming the
  field path, in every string position (field, `String[]` element, `List<String>`
  element, string map key/value); a `ContainerSize` string has no active terminator, so
  any Latin-1 byte, including NUL, is representable there.
- Arrays of `byte`, `int`, `short`, `long` and `String` are written element by element;
  `String` array elements are null-terminated.
- Arrays of objects (annotated structure classes or boxed numbers) are written element by
  element through the same mechanism as `List` elements, mirroring the loader's
  `readArray`/`readContainerEntry` path. Two array shapes have no stream representation and
  are rejected with `FieldWriteException` instead of being silently written as zero bytes:
  arrays of `boolean`/`char`/`float`/`double`, and arrays as container elements (nested
  arrays such as `Item[][]` or `List<Item[]>` — the loader can not instantiate array
  classes). The validator and the loader reject the same shapes (issue 20:
  `UnsupportedTypeException` at validation, a managed `FieldReadException` at load), so the
  support matrix is identical on all three sides.
- `List` elements are written recursively; `String` elements directly (as ISO-8859-1 bytes plus
  the `0` terminator, because the loader reads string entries as null-terminated) and bare
  `Byte`/`Short`/`Integer`/`Long` elements directly (in the byte order of the container
  field, issue 09), other
  elements through a child `OutputStreamBuilder` carrying the element path.
- List element hook: a dumper subclass overrides
  `OutputStreamBuilder.writeListElement(Field, List, int)` instead of copying `writeList`;
  by default it writes the element at the index as a container element with the path
  `field[index]`. It is the dump-side counterpart of the loader's `addListElement`: a list
  that keeps `null` placeholders for multi-slot entries (the Java constant pool of
  annotate4j-classfile) skips them here, where the default path would reject them (the
  issue-12 null contract).
- `Map` fields are written by iterating `entrySet()` and writing each key and each value
  through the same mechanism as list elements.
- Null contract (issue 12): null has no stream representation — the loader has no presence
  encoding — so EVERY null is rejected with a `FieldWriteException` naming the full field
  path (nested fields and container indices, e.g. `inner.values[2]`) before any byte of
  the value is written: a null root object, a null field value of any supported kind
  (boxed scalar, `String`, nested structure, `List`/`Map`/array), a null element of a
  list, map or `String`/object array, and a map entry with a null key or value. Nothing is
  skipped silently (a silent skip wrote fewer elements than the loader reads and
  desynchronized the stream) and no null escapes as an unwrapped `NullPointerException`.
- Sized containers (fixed `@ContainerSize(value)` or counter-based
  `@ContainerSize(fieldName, corrector)`) are verified before writing (issue 06): the actual
  element count (`size()`/array length, counting null elements) must equal the size the
  loader will read, otherwise the dump fails with a `FieldWriteException` naming the field,
  the expected and the actual count — before the first byte of the field is written.
  Until-EOF containers have no declared size and are written as-is. A sized `String` field
  goes through the same check with the same size algorithm (issue 14): its encoded
  ISO-8859-1 byte length (not `String.length()`) must equal the declared byte length,
  otherwise the dump fails with a `FieldWriteException` naming the field path and the
  expected/actual byte count; the value is never padded or truncated silently.
- A field annotated with `SkipBytes` is preceded by the configured number of zero bytes (the
  literal `SkipBytes.value()`, or the counter field named by `SkipBytes.fieldName()`),
  mirroring the loader's skip. The dynamic-count rules are the loader's rules (issue 10): a
  negative count (literal or resolved), a missing counter getter and a non-numeric counter
  value are rejected with a `FieldWriteException`, never silently degraded to a zero skip.
- Nested annotated objects are written recursively through `writeClassInstance`.
- Unsupported values are never written as zero bytes (issue 07): a field whose declared type
  is a scalar with no stream representation (`boolean`/`char`/`float`/`double` and their
  boxes, or an enum), a nested value whose runtime class declares no `@FieldOrder` fields
  (an arbitrary object, a concrete container subtype, ...), and a bare root object that is
  neither a supported number (`Byte`/`Short`/`Integer`/`Long`) nor a structure with
  `@FieldOrder` fields are all rejected with `FieldWriteException` naming the field/type
  instead of a silently successful empty write.
- `FieldPrefix` is emitted before a string, container-element or nested-object value and
  `FieldPostfix` after it
  (`FieldPrefix.value()`, `FieldPostfix.value()`), and the loader consumes and verifies the
  same ISO-8859-1 literals (issue 30), so prefixed/postfixed fields round-trip; on numeric
  scalar fields and primitive numeric arrays the annotations are inert on both sides. Their
  `skipIfFieldNull()` flag is inert
  since the issue-12 null contract: a null field value is rejected before any prefix,
  postfix or value byte is written, so the flag no longer changes the output (kept for API
  compatibility).
- A bare `Number` passed to `dump` is handled by `writeNumber()`, writing `Long`, `Integer`,
  `Short` or `Byte` directly.

## Related Documentation

### Technical Details
- [Binary Loading Architecture](../design/01-binary-loading-architecture.md) - shared annotation metadata model

### Source Files
- src/main/java/annotate4j/core/bin/dump/OutputStreamBuilder.java - the `DumpBuilder` implementation
- src/main/java/annotate4j/core/DumpBuilder.java - `void dump(Object obj) throws FieldWriteException`
- src/main/java/annotate4j/core/bin/dump/exceptions/FieldWriteException.java - write failure
- src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java - ordered field array (shared with the loader)
- src/main/java/annotate4j/core/bin/utils/MemberCache.java - the cache of the getters of the fields: resolved once per (runtime class, field) pair (with the other reflection caches of the loader)
- src/main/java/annotate4j/core/bin/utils/ContainerSizeHelper.java - `@ContainerSize` declaration rules shared with the loader and the validator (issue 16), and the unsigned reading of counter values shared with the loader (u1 for a `byte` counter, u2 for a `short` counter)
- src/main/java/annotate4j/core/bin/annotation/LittleEndian.java - little-endian byte order marker for numeric fields
- src/main/java/annotate4j/core/annotation/FieldPrefix.java - prefix metadata
- src/main/java/annotate4j/core/annotation/FieldPostfix.java - postfix metadata
- src/main/java/annotate4j/core/bin/utils/ReflectionHelper.java - JavaBean getter lookup
- src/test/java/annotate4j/core/bin/utils/MemberCacheGetterCacheTest.java - TestNG test: the getter of a field is resolved once per (runtime class, field) pair — a thousand dumps of a structure with a field of every kind, each of the fifteen sites with a field kind of its own, three racing structures dumped by four threads — every site asks the cache for every value it reads, a missing getter is resolved once and fails every dump, a structure with a field of every kind round-trips, and the lookup itself rejects a field that does not belong to the target class and gives a hidden class (JEP 371) a map of its own
- src/test/java/annotate4j/core/tests/dump/GetterCacheMissingGetterTest.java - TestNG test: a missing getter fails each of the fifteen failure paths of the dumper with the same message and the genuine `NoSuchMethodException` cause — thrown by the lookup itself, a distinct object per dump
- src/test/java/annotate4j/core/tests/dump/GetterCacheReentrantDumpTest.java - TestNG test: a dump re-entered on the same builder — a subclass calls `dump(element)` from `writeListElement` instead of leaving the element to a child builder — makes the remaining fields of the outer structure be asked for the instance of the element; the cache rejects the pair, and the site answers with the lookup by name, uncached, exactly as the base of stage B did: the `FieldWriteException` of a missing getter with the genuine cause, or the value of a getter of the same name of the element class
- src/test/java/annotate4j/core/bin/dump/PackagePrivateGetterDumpTest.java - TestNG test: the invocation of a getter stays in the package of the dumper — a public getter declared by a package-private class of `annotate4j.core.bin.dump` is invoked by every write that reads a value, which would fail with an access error from a class of another package
- src/test/java/annotate4j/core/bin/dump/GetterCallerDumpTest.java - TestNG test: the invocation stays in `OutputStreamBuilder` itself, at each of the fifteen sites — on the stack trace of a getter that throws, the frame below `Method.invoke` is `OutputStreamBuilder`, in the method of the site; one row per site, from the writers of a number and of a `String` to those of the containers and of a nested structure and the size check of a sized container
- src/test/java/annotate4j/core/tests/utils/PublicApiNullSafetyTest.java - TestNG test: the builder rejects a `null` stream in the constructor
- src/test/java/annotate4j/core/tests/roundtrip/ListElementHookRoundTripTest.java - TestNG test: a two-slot entry (the constant-pool model) occupies two positions through `addListElement` / `writeListElement`, sized and until-EOF alike, and round-trips; the plain dumper rejects the placeholder
- src/test/java/annotate4j/core/tests/dump/ShortCounterContainerSizeDumpTest.java - TestNG test: the expected size of a container, a sized string or a `SkipBytes` padding sized by a `short` counter is the unsigned short (u2) the loader reads — 32768..65535 elements round-trip, the boundary `(short) -1` = 65535 — while a `byte` counter stays an unsigned byte and a negative `int` counter stays an error

### Related Functions
- [Annotated Binary Loader](./01-annotated-binary-loader.md) - the read side
- [Structure Validator](./03-structure-validator.md) - validates getters/setters required by dumping

## Implementation Notes

Entry point:

```java
OutputStreamBuilder builder = new OutputStreamBuilder(outputStream);
builder.dump(obj);
```

The builder never closes the stream — the caller owns it — and rejects a `null` stream with
a `NullPointerException` in the constructor, with the same contract as `InputStreamLoader`.

`writeField(Field f)` first verifies the declared size of a sized container field
(`checkContainerSize(Field f)`, issue 06), then emits the `SkipBytes` zero padding
(`writeSkipBytes(Field f)`), then tries, in order: `writeNumber(f)`, `writeContainer(f)`,
`writeString(f)`, `writeClassInstance(f)`; if all fail it throws `FieldWriteException`.

Unsupported-value rejection (issue 07): `writeClassInstance` enters nested serialization
only for structural types. A field whose declared type is a known unsupported scalar
(`isUnsupportedSimpleType`: `boolean`/`char`/`float`/`double` and their boxes, or an enum)
is rejected immediately with a `FieldWriteException` naming the field and the type. A
non-null nested value must be writable (`isWritableNestedValue`): either a supported bare
number (`Byte`/`Short`/`Integer`/`Long`, which the nested dump writes through
`writeNumber()`) or a structure whose class declares at least one `@FieldOrder` field;
anything else would make the cloned builder complete without writing a byte, so it is
rejected with a `FieldWriteException` naming the field and the runtime type. The same rule
applies to a bare root object passed to `dump(Object)` directly: after `writeNumber()` has
declined it, an object with no `@FieldOrder` fields is rejected with a
`FieldWriteException` naming the class. Container elements go through the same nested
dump, so an element without `@FieldOrder` fields fails the dump as well. Previously all of
these cases were silently written as zero bytes, losing the value and desynchronizing
every field after it; the public `DumpBuilder` does not run the validator, so the dumper
performs these checks itself.

Container size check (issue 06): for a `List`/`Map`/array field with a sized
`@ContainerSize`, `checkContainerSize` first verifies the declaration itself against the
rules shared with the loader and the validator (`ContainerSizeHelper.checkDeclaration`,
issue 16) — a fixed size below -1, a fixed size combined with `fieldName()`, an annotation
without any size source, or a `corrector()` outside the counter-based mode is a
configuration error rejected with a `FieldWriteException` before the first byte of the
field, not a size mismatch — then
computes the expected element count with the same
algorithm as `GenericLoader.getContainerReadSpec` — the fixed `value()`, or the counter
field named by `fieldName()` read with the unsigned reinterpretation of the width of the
counter's type, the one rule shared with the loader
(`ContainerSizeHelper.unsignedCounterValue(long, Number)`: a `byte`/`Byte` counter as an
unsigned byte, `raw & 0xFF`; a `short`/`Short` counter as an unsigned short,
`raw & 0xFFFF`; a negative counter of any other numeric type is not reinterpreted and
fails with a negative size) applied before `corrector()` — and compares it with
the actual count (`size()` of the `List`/`Map` or the array length; null elements are
counted, they do not implicitly reduce the actual size). A mismatch throws
`FieldWriteException` naming the field, the expected and the actual count, before the first
byte of the field — including its `SkipBytes` padding — is written, so an oversized or
undersized container can no longer desynchronize the stream on load. This check is also what
coordinates the loader's append semantics (issue 28) with dumping: the loader appends the
read elements to a pre-initialized container, so a `dump(load(...))` round-trip requires the
pre-initialized container to be empty — a container grown by the append no longer matches the
declared size and fails here with the managed `FieldWriteException` instead of writing an
inconsistent stream. Until-EOF containers
have no declared size and are written as-is; a null container is rejected by the field
writer (the issue-12 null contract), so there is no element count to check. A container
field without `@ContainerSize` is not checked either — it is a configuration error
rejected by the validator (`MissingContainerSizeException`). Null elements count toward
the actual size, so a size mismatch can not be masked by declaring `@ContainerSize` equal
to the number of non-null elements (issue-12 requirement); a sized container whose raw
size matches but which contains a null element passes the size check and is then rejected
at the null element itself. A sized `String` field (issue 14) is verified by the same
`checkContainerSize` with the same expected-size algorithm: the actual size is the number
of ISO-8859-1 bytes the string policy produces (`encodeString`, issue 13), not
`String.length()`, because the loader reads exactly the declared number of bytes. A shorter
or longer value is rejected with a `FieldWriteException` naming the field path and the
expected/actual byte count before the field's first byte — the dumper never pads or
truncates a fixed-size string — and a value with no ISO-8859-1 representation is rejected
by the strict encoder before the length comparison.

Counter width (behaviour change to note): the expected size of a counter-sized container
or string used to reinterpret every negative counter in the range -1 to -255 as an
unsigned byte whatever its type. The width now comes from the type of the counter — u1
for `byte`/`Byte`, u2 for `short`/`Short`, and no reinterpretation for any other numeric
type — exactly as the loader reads it. A `short` counter of -25536 therefore expects
40000 elements (formerly the dump failed with "Negative container size -25536") and one
of -200 expects 65336 (formerly 56), while a negative `int`/`long` counter in that range
is now rejected as a negative size instead of matching an unsigned byte count.

String encoding (issues 10, 13): every string — field values, prefix/postfix literals and
list/array/map elements — is written as ISO-8859-1 bytes, which is
byte-for-byte symmetric with the loader's `new String(bytes, StandardCharsets.ISO_8859_1)`
decoding and independent of the platform default charset. `DataOutput.writeBytes` is no
longer used anywhere. `writeString(Field f)` appends the terminator the
loader expects: `StringTerminator.value()` when present, nothing for a `ContainerSize`
string (whose byte length `checkContainerSize` verifies against the declared size —
issue 14; the dumper does not pad or truncate), and the default `0` otherwise. Container string elements
(`writeContainerElement`) always get the `0` terminator because
`GenericLoader.readContainerEntry` reads them null-terminated. String representability
(issue 13): values are encoded by `encodeString(String, String)` with a strict
`CharsetEncoder` (`CodingErrorAction.REPORT` for malformed and unmappable input), so a
character above U+00FF — which has no ISO-8859-1 representation — is rejected with a
`FieldWriteException` naming the field path instead of being silently replaced by the
encoder's default replacement byte (a replacement loses the value and can even produce the
terminator byte itself). When a terminator is active, `checkTerminatorAbsent` rejects a
value whose ENCODED bytes contain the terminator byte — the loader stops at the first
terminator byte, so such a stream could not be read back; the check runs on the encoded
bytes because encoding can introduce the terminator (e.g. U+00E4 encodes to `0xE4`). A
`ContainerSize` string has no active terminator (the loader reads it by fixed length), so
any Latin-1 byte, including NUL, is representable there; values that must contain
arbitrary bytes need such a length-prefixed representation. The round-trip guarantee of
the byte-oriented format is therefore: representable Latin-1 strings round-trip exactly,
and everything else fails the dump loudly instead of loading back changed.

`writeContainer(Field f)` recognises `List`, `Map` and arrays. `writeMap(Field f)` iterates
`entrySet()` and writes key and value through `writeContainerElement`;
`writeList(Field f)` writes each element through `writeListElement(Field f, List list,
int index)`, which by default calls that helper for the element at the index — a subclass
overrides it to skip the `null` placeholders of multi-slot entries, the dump-side
counterpart of the loader's `addListElement`. Either way a null list/map/array element and a map entry with
a null key or value are rejected with a `FieldWriteException` naming the element path
(issue 12 — the loader has no null concept, and the previous silent skip shrank the
container on the wire and desynchronized the load). `writeArray` covers
`byte[]`, `int[]`, `short[]`, `long[]` (`writeLongArray`) and `String[]`; every other
non-primitive component type goes to `writeObjectArray`, which writes each element through
`writeContainerElement` exactly like a list element, so arrays of nested annotated classes
round-trip (previously such a field fell through to `writeClassInstance`, which found no
ordered fields on the array class and silently wrote zero bytes). Unsupported primitive
components (`boolean`/`char`/`float`/`double`) and array elements that are themselves
arrays raise `FieldWriteException` — loud rejection instead of a silent zero-byte write.

`SkipBytes` is honored on dump: `writeSkipBytes(Field f)` resolves the annotation exactly
like the loader (non-zero `value()` wins, otherwise the getter named by `fieldName()`,
read with the same unsigned reinterpretation of a negative counter as a `ContainerSize`
counter: u1 for a `byte`/`Byte` counter, u2 for a `short`/`Short` counter) and writes
that many zero bytes before the field value, so a padded field round-trips. The error rules
match the loader too (issue 10): `getSkipBytes(Field f)` rejects a negative literal or resolved
count, a missing counter getter and a non-numeric counter value with a
`FieldWriteException`, so the dumper and the loader can never disagree on the padding
width.

Round-trip symmetry: with the encoding, terminator, `Map`,
`long[]`, object-array and `SkipBytes` support above, `load(dump(x))` reproduces `x` for
all supported field types (see `src/test/java/annotate4j/core/tests/roundtrip/`).
`@LittleEndian` is honored symmetrically on both sides (issue 09): scalar fields, primitive
and boxed numeric arrays, numeric lists and numeric map keys/values are written and read in
the declared byte order, sized and until-EOF containers alike. `FieldPrefix`/`FieldPostfix`
are symmetric too (issue 30): the loader consumes and verifies the same ISO-8859-1 literals
this dumper writes around every string value, nested object and container element, so
prefixed/postfixed fields round-trip and a mismatching or truncated literal fails the load
with a `FieldReadException`; on numeric scalar fields and primitive numeric arrays the
annotations stay inert on both sides.

Byte order: `isBigEndian(Field)` returns `false` when
`f.getDeclaredAnnotation(LittleEndian.class) != null`. `writeNumber(Field f)` passes the flag to
`writeInt(Field f, boolean bigEndian)`, `writeShort(Field f, boolean bigEndian)` and
`writeLong(Field f, boolean bigEndian)`, and `writeArray(Field f, Class type)` passes it to
`writeShortArray(Field f, boolean bigEndian)` / `writeIntArray(Field f, boolean bigEndian)` /
`writeLongArray(Field f, boolean bigEndian)`,
where every element is reversed with `Short.reverseBytes`/`Integer.reverseBytes`/`Long.reverseBytes`.
`writeContainerElement` passes the same flag to `writeContainerNumber(Number, boolean)`
(issue 09), so a `Byte`/`Short`/`Integer`/`Long` element of a list, map or object array is
written in the byte order of the container field instead of going through a cloned builder
without the field context. The flag does
not apply to `writeByte(Field f)` (single byte, no order) or `writeByteArray(Field f)`. The
getter-less `writeNumber()`/`writeInt()`/`writeShort()`/`writeLong()` path
used when `dump` receives a bare `Number` is likewise always big-endian. Values are read
through JavaBean getters (`getX`), so a public getter is
required for every ordered field. Each getter is resolved against the runtime class of the
instance once per (runtime class, field) pair by `MemberCache.getter(Class, Field)`
(loader performance plan, stage B) and reused by every further dump — by the writer of
every field kind, and by `checkContainerSize` for a sized container, which reads the
value before the writer does. Before the cache the fifteen call sites ran
`ReflectionHelper.getGetter(instance.getClass(), f)` — `Class.getMethod` and the building
of the name — for every value. The invocation of the getter stays in `OutputStreamBuilder`,
which the access check of `Method.invoke` requires of the caller. The cache rejects a field
whose declaring class is not an ancestor of the runtime class of the instance — a pair that
arises when `instance` is replaced in the middle of a dump — in practice by a `dump`
re-entered on the same builder, since a nested value is written by a child builder — and `getterOf` answers the rejection with the lookup by name, uncached, as
every site answered before the cache: the `FieldWriteException` of a missing getter, or a
getter of the same name of the other class. Two lookups are not
(class, field) lookups and stay as they were: the getter of a counter field, looked up by
its name in `getSkipBytes(Field f)` and `getExpectedContainerSize(Field f, ContainerSize cs)`.

Cloning (`OutputStreamBuilder.clone()`): every nested value (a nested structure field, a
list/map/object-array element) is written by a child builder created via `clone()` over the
same `DataOutput`, which is how nesting reuses one output stream. `clone()` delegates to
`super.clone()`, so the clone keeps the runtime class of the builder — a subclass with an
overridden `dump()` also handles the nested values (issue 23, the dump analogue of the loader
issue 11). The copy is shallow: the `DataOutput` and any fields a subclass adds are shared
with the clone by reference; a subclass with mutable per-dump state that must not be shared
between the root and the nested builders has to override `clone()` and copy or reset that
state itself (`instance` needs no handling — `dump(Object)` overwrites it on every call).

Error handling: `dump(Object)` never swallows a write failure. Every `IOException` (from the
stream or from `writeNumber()`), every `NoSuchMethodException`/`IllegalAccessException` from the
getter lookup and every `InvocationTargetException` thrown by a getter is rethrown as
`FieldWriteException` with the original exception as its cause, so a failed dump always aborts
with an exception instead of producing a silently truncated stream. A missing getter fails
every dump the same way with the getter cache too: "there is no getter" is a cached answer,
and on that path the lookup runs once more, so the cause is the `NoSuchMethodException` the
JDK itself throws — `Cannot find getter for <field> in class <class>`.

Null contract (issue 12): null has no stream representation — the loader has no presence
encoding — so `dump` rejects every null with a `FieldWriteException` before any byte of the
value (prefix, value or postfix) is written: the null root object, a null field value of any
supported kind (boxed scalar, `String`, nested structure, `List`/`Map`/array — the boxed
scalars and arrays previously escaped as unwrapped `NullPointerException`s), a null element
of a list, map or `String`/object array, and a map entry with a null key or value (previously
all of these were either skipped silently or written as zero bytes, desynchronizing the
loader). The error names the full field path, threaded through nested dumps by
`fieldPathPrefix`/`childBuilder(String)`: nested fields and container indices appear as
`inner.values[2]`, map entries as `map[0].key`/`.value`. Because a null value never reaches
`writePrefix(Field)`/`writePostfix(Field)`, no prefix or postfix is ever written for a null
value and the `skipIfFieldNull()` flags of `FieldPrefix`/`FieldPostfix` (default `true`) are
inert — one uniform documented contract for every field kind; the attributes are kept for
API compatibility.

---
*Last updated: 2026-12-11*
*Areas: annotate4j-core, annotate4j.core.bin.dump*
