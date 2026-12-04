# Annotated Binary Loader Function

## Description

Reads a binary stream into Java objects whose classes are annotated with the library's
annotations. The loader is generic: it does not know any concrete file format — it walks the
fields of the target structure class in `@FieldOrder` order, reads each field according to its
Java type (numeric scalar, numeric array, `List`, `Map`, `String`, or a nested annotated class) and
injects the values through the JavaBean setters.

## Key Features

- Field-by-field reading in the explicit order given by the `FieldOrder` annotation
  (`FieldOrder.index()`), because reflection does not define field order.
- Scalar types `byte`, `short`, `int`, `long` (and their boxed forms) read from a `DataInput`.
- Big-endian by default; a field annotated with `LittleEndian` is read reversed.
- Arrays of `byte`/`short`/`int`/`long` and `List<T>` containers whose size comes from
  the `ContainerSize` annotation (`ContainerSize.value()` or `ContainerSize.fieldName()` +
  `ContainerSize.corrector()`); when a `List` has no `ContainerSize`, `getContainerSize`
  returns `Long.MAX_VALUE` and the list is read until the stream ends.
- `Map<K, V>` fields: `ContainerSize` gives the number of key/value pairs; each pair is read as
  one key entry followed by one value entry. Key and value types are taken from the field's
  generic parameters — numeric scalars, `String` (read as a zero-terminated value) or a nested
  annotated class. Without `ContainerSize` the map is read until the stream ends, and the last
  partial pair is kept when a truncated key could still be completed.
- Containers that already hold data are appended to: if the field's getter returns a `List` /
  `Map`, the loader fills that same instance and no setter is called; a setter is only required
  when the loader has to create the container itself.
- `String` fields: three encodings, chosen by annotations. With `StringTerminator` the
  terminator byte (`StringTerminator.value()`, default `0`) ends the value. Otherwise, with
  `ContainerSize` the length is taken from the annotation. With neither annotation the field is
  read as a null-terminated string (terminator `0`). Bytes are decoded one byte per char
  (ISO-8859-1); when both annotations are present `StringTerminator` wins.
- Nested structure classes are instantiated recursively; the loader clones itself over the
  same `DataInput`, so the stream position is shared. `GenericLoader` implements `Cloneable`
  and `clone()` delegates to `super.clone()`, so the clone keeps the runtime class of the
  loader — a subclass with overridden read methods also handles the nested structures
  (issue 11).
- Variable injection: a field annotated with `Inject` (`String fieldName()`) pulls the value
  from a getter of the current instance (or from an already injected map) and re-injects it into
  nested instances. `Inject` is `@Repeatable(InjectContainer.class)`, so one field can carry
  several injection declarations; the loader resolves a single `@Inject` and expands
  `InjectContainer.value()` (`Inject[] value()`,
  `src/main/java/annotate4j/core/bin/annotation/InjectContainer.java`), so multiple values are
  collected and injected for the same field. The injection map is scoped per loader subtree:
  every clone created for a nested structure or a switched inheritor receives a copy of the
  map, so values added deep in the tree stay visible to that subtree's descendants but do not
  leak back to ancestors or sideways into sibling subtrees (issue 13).
- Injection is best-effort on the receiving side: `InputStreamLoader.injectVariable` resolves
  the setter by exact value type first, then by setter name with assignability (a
  `setX(List)` accepts any `List` implementation), and a key with no matching setter on the
  target class is skipped with a `WARNING` naming the field instead of failing the load
  (issue 13).
- Byte skipping before a field is read: a field annotated with `SkipBytes` makes the loader
  advance the stream by that many bytes before the value is read. The count comes from
  `SkipBytes.value()` (a non-zero literal), or, when `value()` is `0`, from the getter of the
  field named by `SkipBytes.fieldName()` (`String fieldName() default ""`,
  `int value() default 0`); only positive counts are applied.
- Dynamic subclass selection after the fields of a structural class are read: if the class
  implements `HasInheritor`, the recorded field values are used to obtain the concrete
  inheritor class, the already read values are copied into it (`CastHelperImpl.cast`) and
  loading continues on the inheritor.
- Graceful end of file for the last record of a `List` or `Map`: a partially created instance
  can be carried on the thrown `FieldReadException` via `getPartialCreatedInstance()` and is
  added to the container (as the last list element, or as the value of the last read key).

## Related Documentation

### Technical Details
- [Binary Loading Architecture](../design/01-binary-loading-architecture.md) - how the annotation metadata drives reading
- [Structure Validation Design](../design/02-structure-validation.md) - checks that a structure class is loadable

### Source Files
- src/main/java/annotate4j/core/bin/loader/InputStreamLoader.java - concrete loader over an `InputStream` / `DataInput`
- src/main/java/annotate4j/core/bin/loader/GenericLoader.java - abstract base with all read helpers and self-cloning
- src/main/java/annotate4j/core/Loader.java - `Object load() throws FieldReadException`
- src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java - builds the ordered field array
- src/main/java/annotate4j/core/bin/annotation/ContainerSize.java - container length metadata
- src/main/java/annotate4j/core/bin/annotation/Inject.java - value injection metadata (repeatable)
- src/main/java/annotate4j/core/bin/annotation/InjectContainer.java - container for repeated `Inject` annotations
- src/main/java/annotate4j/core/bin/annotation/StringTerminator.java - terminator byte for `String` fields
- src/main/java/annotate4j/core/bin/annotation/SkipBytes.java - number of bytes to skip before a field
- src/main/java/annotate4j/core/bin/annotation/FieldOrder.java - field ordering
- src/main/java/annotate4j/core/bin/annotation/LittleEndian.java - byte order switch
- src/main/java/annotate4j/core/HasInheritor.java - interface enabling dynamic subclass selection
- src/main/java/annotate4j/core/bin/utils/ClassSwitcherImpl.java - resolves the inheritor class
- src/main/java/annotate4j/core/bin/utils/CastHelperImpl.java - copies read field values to the inheritor

### Related Functions
- [Binary Dumper](./02-binary-dumper.md) - the write side of the same annotation model
- [Structure Validator](./03-structure-validator.md) - validates a class before it is loaded

## Implementation Notes

Usage (entry point is the concrete loader; the root object must exist before loading):

```java
InputStreamLoader loader = new InputStreamLoader(inputStream, structureInstance);
Object structure = loader.load();
```

`InputStreamLoader.readField(Field f)` dispatches in this order: `readNumber(...)` (`null` means
the type is not numeric and falls through silently), `readContainer(f)` (array, `List`, `Map` or
`String`), then `readClassInstance(f)`. The `Method` resolved for the field is cached in the
per-instance `GenericLoader.methodsByField` map and
`ReflectionHelper.getSetter(instance.getClass(), f.getName(), f.getType())` is only called on a
cache miss. The cache is an instance field (issue 08): the resolved setter depends on the runtime
class of the instance, so a JVM-wide static cache could hand a subclass a setter resolved for a
sibling subclass; per-instance caches also keep concurrent loads independent and let the cached
`Field` keys be garbage-collected together with the loader. Self-clones created for nested
structures share the cache maps of their creator (issue 11), so all loaders of one load tree
reuse the same resolved setters and a container of nested structures pays the lookup once per
field. A missing setter is tolerated at that point — the `NoSuchMethodException` is caught in
`readField` and logged at `FINE` (issue 12) — because a container field whose getter returns an
already initialized `List`/`Map` never needs one; a field whose type is not settable fails later
with `FieldReadException("Can not invoke setter for field " + f.getName() + ": method not found")`
instead of at lookup time; a public JavaBean setter is still mandatory for the value to be stored.
In `GenericLoader.readContainer` `java.util.List`, arrays, `String.class` and `java.util.Map` are
recognised; `readList` takes the element type from the field's generic parameter and
`readMap(Field f)` takes both the key and the value type
(`((Class) ((ParameterizedType) t).getActualTypeArguments()[0]` / `[1]`).

`GenericLoader.readMap(Field f)` mirrors `readList`: it obtains the existing map through
`ReflectionHelper.getGetter(instance.getClass(), f.getName())`, otherwise creates a `new HashMap()`
and, only in that case, stores it through
`ReflectionHelper.getSetter(instance.getClass(), f.getName(), f.getType())` (the setter is
looked up by the field's declared type). The pairs are read with
`readContainerEntry(keyClass, null)` / `readContainerEntry(valueClass, null)` — with a `null`
`Field`, so no `LittleEndian` annotation applies to map entries and they are always big-endian.
`readList` follows the same "fill the existing list, set only when newly created" pattern. Inside
a container, `readContainerEntry` handles numeric scalars, `String.class` (delegating to the
private `readNullTerminatedString(byte terminator)` with terminator `0`, which reads bytes until
the terminator and decodes them as ISO-8859-1), and otherwise nested annotated classes.

String reading lives in `GenericLoader.readString(Field f)`: both annotations are resolved with
`AnnotationHelper.getAnnotationOrNull` (`StringTerminator.class` and `ContainerSize.class`), then
one of three branches runs. With `StringTerminator` present the value is read by
`readNullTerminatedString(t.value())`, which loops on `in.readUnsignedByte()` until the
terminator byte and decodes the collected bytes as ISO-8859-1. Otherwise `ContainerSize` selects
a fixed-size read: `new String(readByteArray(getContainerSize(f)), StandardCharsets.ISO_8859_1)`.
With neither annotation the field defaults to a null-terminated string
(`readNullTerminatedString((byte) 0)`); `getContainerSize` is not called in this branch, so its
`Long.MAX_VALUE` fallback is unreachable from `readString`. When both annotations are present the
terminator branch wins. The terminated branches wrap `EOFException` in `FieldReadException`
(whose `getCause()` stays the `EOFException`); the fixed-size branch lets `readByteArray`
propagate the raw `IOException`. Both reach `readField`/`load`, so a truncated trailing string
still gets the partial-instance handling of `readList`.

Loader ↔ dumper contract (issue 10): all string bytes on both sides are ISO-8859-1
(`new String(bytes, StandardCharsets.ISO_8859_1)` here, `String.getBytes` in the dumper), so
the result never depends on the platform default charset; the dumper writes the terminator
this loader expects (`StringTerminator.value()`, default `0`, none for `ContainerSize`
strings) and mirrors `SkipBytes` with zero bytes, `Map` and `long[]`, so `load(dump(x))`
reproduces `x` for all supported field types. Note that `FieldPrefix`/`FieldPostfix` are
dump-only metadata: this loader never reads them, so prefixed fields do not round-trip.
Characters above U+00FF have no ISO-8859-1 representation and are replaced when written —
the format is byte-oriented, one byte per char.

`GenericLoader.getContainerSize(Field f)` returns `Long.MAX_VALUE` when the field carries no
`ContainerSize` annotation; otherwise it uses `value()` or the getter of the counter field
named by `fieldName()`. A raw counter value in the range -1 to -255 is the sign-extended form
of an unsigned byte counter and is first reinterpreted with `raw & 0xFF` (so -56 becomes 200);
`corrector()` is added after this reinterpretation, and a negative total raises
`FieldReadException("Negative container size ...")`. `readArray` additionally rejects a size
greater than `Integer.MAX_VALUE` (including the `Long.MAX_VALUE` no-annotation fallback) with a
`FieldReadException` before allocating, so an unsized array fails with a meaningful error
instead of `NegativeArraySizeException`. A failure to invoke the counter getter is wrapped in
`FieldReadException("Can not invoke getter ...")`; a missing getter still raises
`WrongContainerSizeFieldException`.

Skipping is resolved per field by `GenericLoader.getSkipBytes(Field f)`, called at the start of
`InputStreamLoader.readField` and applied with `in.skipBytes(skipBytes)` only when the result is
greater than zero. The annotation itself is cached in the per-instance
`GenericLoader.skipBytesForField` map (`Map<Field, SkipBytes>`); a field without the annotation is
cached as a `null` value and a `containsKey` test distinguishes "not looked up yet" from "no
annotation", so the lookup costs one reflection call per field and yields `0`. A non-zero
`SkipBytes.value()` wins; `0` falls back to the getter of `fieldName()`, whose numeric result is
used as the count (a negative value in the range -1 to -255 is likewise reinterpreted as an
unsigned byte with `l & 0xFF`).

Endianness is decided per field in `GenericLoader.readContainerEntry` and
`InputStreamLoader.readField` by testing `f.getDeclaredAnnotation(LittleEndian.class)`;
`Long.reverseBytes`, `Integer.reverseBytes` and `Short.reverseBytes` implement it.

Injection is resolved per field in `InputStreamLoader.load()` by two
`AnnotationHelper.getAnnotationOrNull` lookups — one for `Inject.class` and one for
`InjectContainer.class`. The single annotation and `injectContainer.value()` entries are added to
a `List<Inject>` that is then walked; each entry is looked up in `injectedVariable`, then via
`ReflectionHelper.getGetter(instance.getClass(), inject.fieldName())`, and stored in
`injectedVariable` under `inject.fieldName()` with `isNeedInjection = true`. A missing getter or a
`null` value raises `FieldReadException`. On the receiving side
`InputStreamLoader.injectVariable(Object injectable, Map<String, Object> injectedVariable)`
resolves the setter for each key by exact value type first, then by scanning the one-argument
setters of that name for an assignable parameter type (boxed for primitives), preferring the most
specific match; a key with no matching setter — a target class is not required to implement a
setter for every injected variable — is skipped with a `WARNING` logged by `InputStreamLoader`
naming the field, so a typo in `@Inject.fieldName` is diagnosable (issue 13).

Only field-level annotations are read in this commit: `AnnotationHelper.getAnnotationOrNull`
contains the method-level lookup commented out, so annotating setters/getters has no effect.
The grammar-oriented annotations (`Terminal`, `NonterminalCount`, `EnumCount`,
`GrammarSwitch`, `SwitchSuite`, `OneOf`) previously declared in
`src/main/java/annotate4j/core/annotation/` no longer exist in the code base. The
`StringTerminator` annotation (`src/main/java/annotate4j/core/bin/annotation/StringTerminator.java`)
is the one used by `readString`.

---
*Last updated: 2026-12-04*
*Areas: annotate4j-core, annotate4j.core.bin.loader*
