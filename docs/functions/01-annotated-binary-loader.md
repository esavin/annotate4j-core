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
- `String` fields: the terminator byte named by the field-level `StringTerminator` annotation
  (`StringTerminator.value()`, default `0`) ends the value; every byte before it is appended as a
  `char`. Without `StringTerminator` the length is taken from `ContainerSize` and the bytes are
  decoded with `new String(byte[])` (platform default charset). A zero/absent container size
  makes the field unreadable, so the loader falls through and fails with
  `FieldReadException("Can not read java.lang.String")`.
- Nested structure classes are instantiated recursively; the loader clones itself over the
  same `DataInput`, so the stream position is shared.
- Variable injection: a field annotated with `Inject` (`String fieldName()`) pulls the value
  from a getter of the current instance (or from an already injected map) and re-injects it into
  nested instances. `Inject` is `@Repeatable(InjectContainer.class)`, so one field can carry
  several injection declarations; the loader resolves a single `@Inject` and expands
  `InjectContainer.value()` (`Inject[] value()`,
  `src/main/java/annotate4j/core/bin/annotation/InjectContainer.java`), so multiple values are
  collected and injected for the same field.
- Injection is best-effort on the receiving side: `InputStreamLoader.injectVariable` skips a
  variable whose key has no matching setter on the target class instead of failing the load.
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
static `GenericLoader.methodsByField` map and
`ReflectionHelper.getSetter(instance.getClass(), f.getName(), f.getType())` is only called on a
cache miss. A missing setter is tolerated at that point (the `NoSuchMethodException` is swallowed
in `readField`), so a field whose type is not settable now fails later with
`FieldReadException("Can not invoke setter for field " + f.getName() + ": method not found")`
instead of at lookup time; a public JavaBean setter is still mandatory for the value to be stored.
In `GenericLoader.readContainer` `java.util.List`, arrays, `String.class` and `java.util.Map` are
recognised; `readList` takes the element type from the field's generic parameter and
`readMap(Field f)` takes both the key and the value type
(`((Class) ((ParameterizedType) t).getActualTypeArguments()[0]` / `[1]`).

`GenericLoader.readMap(Field f)` mirrors `readList`: it obtains the existing map through
`ReflectionHelper.getGetter(instance.getClass(), f.getName())`, otherwise creates a `new HashMap()`
and, only in that case, stores it through
`ReflectionHelper.getSetter(instance.getClass(), f.getName(), List.class)` (note the setter is
looked up with `List.class`, not `Map.class`). The pairs are read with
`readContainerEntry(keyClass, null)` / `readContainerEntry(valueClass, null)` — with a `null`
`Field`, so no `LittleEndian` annotation applies to map entries and they are always big-endian.
`readList` follows the same "fill the existing list, set only when newly created" pattern. Inside
a container, `readContainerEntry` handles numeric scalars, `String.class` (delegating to the
private `readNullTerminatedString()`, which reads bytes until a `0` byte and appends `(char) b`),
and otherwise nested annotated classes.

String reading lives in `GenericLoader.readString(Field f)`: it looks the annotation up with
`AnnotationHelper.getAnnotation(instance.getClass(), f, StringTerminator.class)` (catching
`AnnotationNotSpecifiedException`), then loops on `readByte()` until the terminator byte is seen. Without a `StringTerminator` it calls
`getContainerSize(f)` and `readByteArray(containerSize)`. The guard around the terminated read is
`if (t != null || (t == null && cs == null))` — but the `ContainerSize` lookup result is assigned
to a `cs` declared inside the `catch` block and is not in scope there, so the `cs` consulted is
the `ClassSwitcher cs` field that `GenericLoader` itself declares; that branch is therefore taken
only when `StringTerminator` is present, and a string without `StringTerminator` always uses the `ContainerSize` path. `readString` returns `false` when it
read nothing, which makes `readField` fall through to `readClassInstance`. An `EOFException`
raised inside `readString` propagates as `IOException` and is wrapped by `readField`, so a
truncated trailing string still gets the partial-instance handling of `readList`.

`GenericLoader.getContainerSize(Field f)` returns `Long.MAX_VALUE` when the field carries no
`ContainerSize` annotation; otherwise it uses `value()` or the getter of the counter field
named by `fieldName()`, adding `corrector()`. A negative small counter value (greater than -256,
i.e. in the range -1 to -255) is reinterpreted as a signed byte. A failure to invoke the counter getter is wrapped in
`FieldReadException("Can not invoke getter ...")`; a missing getter still raises
`WrongContainerSizeFieldException`.

Skipping is resolved per field by `GenericLoader.getSkipBytes(Field f)`, called at the start of
`InputStreamLoader.readField` and applied with `in.skipBytes(skipBytes)` only when the result is
greater than zero. The annotation itself is cached in the static
`GenericLoader.skipBytesForField` map (`Map<Field, SkipBytes>`); a field without the annotation is
cached as a `null` value and a `containsKey` test distinguishes "not looked up yet" from "no
annotation", so the lookup costs one reflection call per field and yields `0`. A non-zero
`SkipBytes.value()` wins; `0` falls back to the getter of `fieldName()`, whose numeric result is
used as the count (a negative value in the range -1 to -255 is likewise reinterpreted as a
signed byte).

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
catches `NoSuchMethodException` and skips that key — a target class is not required to implement
a setter for every injected variable.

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
