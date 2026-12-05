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
- `String` fields are written as ISO-8859-1 bytes (`String.getBytes(StandardCharsets.ISO_8859_1)`),
  never with the platform default charset, followed by the terminator byte the loader expects:
  the `StringTerminator.value()` when the field carries that annotation, the default `0`
  otherwise; a `ContainerSize` string field is written as-is, without a terminator.
- Arrays of `byte`, `int`, `short`, `long` and `String` are written element by element;
  `String` array elements are null-terminated.
- Arrays of objects (annotated structure classes or boxed numbers) are written element by
  element through the same mechanism as `List` elements, mirroring the loader's
  `readArray`/`readContainerEntry` path. Two array shapes have no stream representation and
  are rejected with `FieldWriteException` instead of being silently written as zero bytes:
  arrays of `boolean`/`char`/`float`/`double`, and arrays as container elements (nested
  arrays such as `Item[][]` or `List<Item[]>` — the loader can not instantiate array
  classes).
- `List` elements are written recursively; `String` elements directly (as ISO-8859-1 bytes plus
  the `0` terminator, because the loader reads string entries as null-terminated) and bare
  `Byte`/`Short`/`Integer`/`Long` elements directly (in the byte order of the container
  field, issue 09), other
  elements through a cloned `OutputStreamBuilder`. Null list elements can not be represented
  in the stream and are skipped silently (documented behavior).
- `Map` fields are written by iterating `entrySet()` and writing each key and each value
  through the same mechanism as list elements; an entry with a null key or value is skipped
  entirely so the remaining pairs stay in sync.
- Sized containers (fixed `@ContainerSize(value)` or counter-based
  `@ContainerSize(fieldName, corrector)`) are verified before writing (issue 06): the actual
  element count (`size()`/array length, counting null elements) must equal the size the
  loader will read, otherwise the dump fails with a `FieldWriteException` naming the field,
  the expected and the actual count — before the first byte of the field is written.
  Until-EOF containers have no declared size and are written as-is.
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
  (`FieldPrefix.value()`, `FieldPostfix.value()`); their `skipIfFieldNull()` flag controls
  whether the prefix/postfix is written when the field value is `null`.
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
- src/main/java/annotate4j/core/bin/annotation/LittleEndian.java - little-endian byte order marker for numeric fields
- src/main/java/annotate4j/core/annotation/FieldPrefix.java - prefix metadata
- src/main/java/annotate4j/core/annotation/FieldPostfix.java - postfix metadata
- src/main/java/annotate4j/core/bin/utils/ReflectionHelper.java - JavaBean getter lookup

### Related Functions
- [Annotated Binary Loader](./01-annotated-binary-loader.md) - the read side
- [Structure Validator](./03-structure-validator.md) - validates getters/setters required by dumping

## Implementation Notes

Entry point:

```java
OutputStreamBuilder builder = new OutputStreamBuilder(outputStream);
builder.dump(obj);
```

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
`@ContainerSize`, `checkContainerSize` computes the expected element count with the same
algorithm as `GenericLoader.getContainerReadSpec` — the fixed `value()`, or the counter
field named by `fieldName()` with the unsigned-byte reinterpretation of a negative raw
value in the byte range (`raw & 0xFF`) applied before `corrector()` — and compares it with
the actual count (`size()` of the `List`/`Map` or the array length; null elements are
counted, they do not implicitly reduce the actual size). A mismatch throws
`FieldWriteException` naming the field, the expected and the actual count, before the first
byte of the field — including its `SkipBytes` padding — is written, so an oversized or
undersized container can no longer desynchronize the stream on load. Until-EOF containers
have no declared size and are written as-is; a null container writes no value bytes and is
not checked (the issue-12 null contract). A container field without `@ContainerSize` is not
checked either — it is a configuration error rejected by the validator
(`MissingContainerSizeException`).

String encoding (issue 10): every string — field values, prefix/postfix literals and
list/array/map elements — is written as ISO-8859-1 bytes (`String.getBytes`), which is
byte-for-byte symmetric with the loader's `new String(bytes, StandardCharsets.ISO_8859_1)`
decoding and independent of the platform default charset. `DataOutput.writeBytes` is no
longer used anywhere. `writeStringValue(Field f, String s)` appends the terminator the
loader expects: `StringTerminator.value()` when present, nothing for a `ContainerSize`
string (the caller must make the byte length match the fixed size — the dumper does not
pad or truncate), and the default `0` otherwise. Container string elements
(`writeContainerElement`) always get the `0` terminator because
`GenericLoader.readContainerEntry` reads them null-terminated. Because characters above
U+00FF have no ISO-8859-1 representation, such characters are replaced on write; the
format is byte-oriented, one byte per char.

`writeContainer(Field f)` recognises `List`, `Map` and arrays. `writeMap(Field f)` iterates
`entrySet()` and writes key and value through `writeContainerElement`, the same helper
`writeList(Field f)` uses for elements; a null list element is skipped silently, and a map
entry with a null key or value is skipped as a whole (the loader has no null concept for
container entries, so a skipped null can not desynchronize the pairs). `writeArray` covers
`byte[]`, `int[]`, `short[]`, `long[]` (`writeLongArray`) and `String[]`; every other
non-primitive component type goes to `writeObjectArray`, which writes each element through
`writeContainerElement` exactly like a list element, so arrays of nested annotated classes
round-trip (previously such a field fell through to `writeClassInstance`, which found no
ordered fields on the array class and silently wrote zero bytes). Unsupported primitive
components (`boolean`/`char`/`float`/`double`) and array elements that are themselves
arrays raise `FieldWriteException` — loud rejection instead of a silent zero-byte write.

`SkipBytes` is honored on dump: `writeSkipBytes(Field f)` resolves the annotation exactly
like the loader (non-zero `value()` wins, otherwise the getter named by `fieldName()`,
with the same unsigned-byte reinterpretation of a negative counter) and writes that many
zero bytes before the field value, so a padded field round-trips. The error rules match
the loader too (issue 10): `getSkipBytes(Field f)` rejects a negative literal or resolved
count, a missing counter getter and a non-numeric counter value with a
`FieldWriteException`, so the dumper and the loader can never disagree on the padding
width.

Round-trip symmetry and the remaining asymmetry: with the encoding, terminator, `Map`,
`long[]`, object-array and `SkipBytes` support above, `load(dump(x))` reproduces `x` for
all supported field types (see `src/test/java/annotate4j/core/tests/roundtrip/`).
`@LittleEndian` is honored symmetrically on both sides (issue 09): scalar fields, primitive
and boxed numeric arrays, numeric lists and numeric map keys/values are written and read in
the declared byte order, sized and until-EOF containers alike. One divergence remains
by design: `FieldPrefix`/`FieldPostfix` bytes are written but ignored by the loader, so
prefixed/postfixed fields do not round-trip.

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
used when `dump` receives a bare `Number` is likewise always big-endian. Values are read through
JavaBean getters (`ReflectionHelper.getGetter(instance.getClass(), f)`), so a public getter is
required for every ordered field.

Cloning (`OutputStreamBuilder.clone()`) returns a new builder over the same `DataOutput`, which
is how nesting reuses one output stream.

Error handling: `dump(Object)` never swallows a write failure. Every `IOException` (from the
stream or from `writeNumber()`), every `NoSuchMethodException`/`IllegalAccessException` from the
getter lookup and every `InvocationTargetException` thrown by a getter is rethrown as
`FieldWriteException` with the original exception as its cause, so a failed dump always aborts
with an exception instead of producing a silently truncated stream.

`FieldPrefix.skipIfFieldNull()` and `FieldPostfix.skipIfFieldNull()` (default `true`) are
honored by `writePrefix(Field, boolean)`/`writePostfix(Field, boolean)`: when the field value
is `null` and the flag is `true`, neither the prefix/postfix nor the value is written; when
the flag is `false`, the prefix/postfix is still emitted for a `null` value (without any value
bytes). The flags of prefix and postfix are consulted independently. This applies to `String`
fields, `String[]` elements and nested objects; `List` elements are unaffected because null
list elements are skipped before any prefix is written.

---
*Last updated: 2026-12-05*
*Areas: annotate4j-core, annotate4j.core.bin.dump*
