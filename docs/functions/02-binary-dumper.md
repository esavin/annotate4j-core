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
  The same applies element-wise to `short[]` and `int[]` fields annotated with `LittleEndian`.
- `String` fields are written as bytes (`writeBytes`).
- Arrays of `byte`, `int`, `short` and `String` are written element by element.
- `List` elements are written recursively; `String` elements directly, other elements through
  a cloned `OutputStreamBuilder`.
- Nested annotated objects are written recursively through `writeClassInstance`.
- `FieldPrefix` is emitted before a string/container value and `FieldPostfix` after it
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

`writeField(Field f)` tries, in order: `writeNumber(f)`, `writeContainer(f)`, `writeString(f)`,
`writeClassInstance(f)`; if all fail it throws `FieldWriteException`.

Byte order: `isBigEndian(Field)` returns `false` when
`f.getDeclaredAnnotation(LittleEndian.class) != null`. `writeNumber(Field f)` passes the flag to
`writeInt(Field f, boolean bigEndian)`, `writeShort(Field f, boolean bigEndian)` and
`writeLong(Field f, boolean bigEndian)`, and `writeArray(Field f, Class type)` passes it to
`writeShortArray(Field f, boolean bigEndian)` / `writeIntArray(Field f, boolean bigEndian)`,
where every element is reversed with `Short.reverseBytes`/`Integer.reverseBytes`. The flag does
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
*Last updated: 2026-12-04*
*Areas: annotate4j-core, annotate4j.core.bin.dump*
