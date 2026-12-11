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
- Big-endian by default; a field annotated with `LittleEndian` is read reversed. The rule is
  uniform (issue 09): it covers scalar fields, primitive and boxed numeric arrays, numeric
  `List` elements and numeric `Map` keys/values, sized and until-EOF containers alike;
  `byte` and non-numeric positions have no byte order, so the annotation is a no-op there.
- `FieldPrefix`/`FieldPostfix` literals are consumed and verified (issue 30): wherever the
  dumper writes the ISO-8859-1 literal bytes — around a `String` value, a nested object and
  every container element (list element, map key and value, `String[]` and object-array
  element) — the loader reads exactly the same bytes back, so prefixed fields round-trip. A
  mismatching literal (corrupted or foreign stream) and a literal truncated by the end of
  the stream fail the load with a `FieldReadException`; the truncated case carries the
  stream-EOF marker, so until-EOF containers classify it correctly. On numeric scalar
  fields and primitive numeric arrays the annotations are inert on both sides.
- Arrays of `byte`/`short`/`int`/`long` (each element read in the byte order declared by the
  field's `LittleEndian` annotation, big-endian by default), `String[]` arrays
  (each element read as a null-terminated string, mirroring the dumper) and arrays of
  nested annotated classes (each element read as a nested class instance, mirroring the
  dumper). Array forms with no stream representation — `boolean`/`char`/`float`/`double`
  arrays and arrays as container entries (nested arrays such as `int[][]` or
  `List<int[]>`) — are rejected with a managed `FieldReadException` naming the class, the
  field and the array type, in both the sized and the until-EOF mode (issue 20, the same
  support matrix as the dumper and the validator), never with an unchecked
  `ClassCastException`. `List<T>`
  containers, whose size comes from
  the `ContainerSize` annotation: `ContainerSize.value()` (a fixed count),
  `ContainerSize.fieldName()` + `ContainerSize.corrector()` (a counter field, read as an
  unsigned value of the width of its type: `byte` as u1, `short` as u2), or
  `ContainerSize.untilEof()` — `true` reads the container until the end of the stream
  (issue 14). A container field without `ContainerSize`, or with an annotation that names
  no size source, is a configuration error: the loader fails fast with a
  `FieldReadException` naming the field and the validator rejects the structure.
- `Map<K, V>` fields: `ContainerSize` gives the number of key/value pairs; each pair is read as
  one key entry followed by one value entry. Key and value types are taken from the field's
  generic parameters — numeric scalars, `String` (read as a zero-terminated value) or a nested
  annotated class. With `ContainerSize.untilEof()` the map is read until the stream ends.
- Until-EOF containers (`List`, `Map` and arrays uniformly): an end of stream exactly between
  two elements is the normal termination; an end of stream in the middle of an element means
  the stream is truncated and fails the load with a `FieldReadException` naming the container
  field ("Truncated stream: ..."), instead of silently accepting a partial last element
  (issue 14). An until-EOF container must be the last thing the structure reads: whatever
  follows it can never be read, so the validator rejects every other placement
  (`MisplacedUntilEofException`). The boundary decision is exact: the loader counts the bytes consumed from the
  stream, so even a scalar element cut in half (e.g. two bytes of an `int`) is detected.
- List element hook for formats whose stream entries do not map one-to-one to list
  elements: a loader subclass overrides `GenericLoader.addListElement(Field, List, Object)`
  instead of copying `readList`. It stores the element just read and returns how many
  positions of the container that element occupies, so the sized loop still stops at the
  declared size and the until-EOF loop counts positions; the default stores the element as
  the single entry it is and returns 1. The model is the Java constant pool of
  annotate4j-classfile, where a two-slot `CONSTANT_Long_info` is kept as one object
  followed by a `null` placeholder. The clone tree keeps the subclass in charge, so the
  override applies to nested structures as well.
- An until-EOF element (or map pair) that is read successfully but consumes no bytes fails
  the load fast with a `FieldReadException` ("... consumed no bytes: ...") before it is added
  to the container (issue 01): such a zero-width element never requests the stream, so the
  loop would otherwise never see the end of stream and would grow the container until the
  heap is exhausted. Over a raw `DataInput` — where no byte position is available — progress
  is measured by a read-operation byte counter shared by the whole loader tree.
- Only a genuine end of the stream terminates an until-EOF container (issue 03): an
  `EOFException` thrown by application code — an element constructor, a setter or an
  injection callback — always fails the load with the original cause preserved, both at an
  element boundary and after a partial read; it is never swallowed as the normal end of the
  container nor misreported as a truncated stream.
- Containers that already hold data are appended to (issue 28): if the field's getter returns
  a `List`/`Map`, the loader fills that same instance and no setter is called — such a field
  needs no setter at all and passes validation without one. A setter is only required when
  the getter returns `null` and the loader has to create the container itself; that case
  fails fast with a `FieldReadException` before any container byte is read from the stream.
  A pre-initialized container that will receive elements must be mutable: an immutable one
  (`List.of()`, `Map.of()`, `Collections.unmodifiableList`, ...) fails the load with a
  `FieldReadException` naming the field and keeping the `UnsupportedOperationException` as
  the cause — never a raw unchecked exception after a partial read. An immutable container
  stays legal when the load adds no elements to it (e.g. a zero-size container). Because the
  loader appends rather than replaces, a `dump(load(...))` round-trip requires an empty
  pre-initialized container: a container grown by the append no longer matches the declared
  `@ContainerSize`, and the dumper rejects it with a managed `FieldWriteException` (the
  issue 06 size check) instead of writing an inconsistent stream.
- `String` fields: three encodings, chosen by annotations. With `StringTerminator` the
  terminator byte (`StringTerminator.value()`, default `0`) ends the value. Otherwise, with
  `ContainerSize` the length is taken from the annotation. With neither annotation the field is
  read as a null-terminated string (terminator `0`). Bytes are decoded one byte per char
  (ISO-8859-1); when both annotations are present `StringTerminator` wins — a combination
  the validator rejects (`AmbiguousStringSizeException`), because the dumper enforces the
  declared size the loader ignores. A fixed
  `ContainerSize` length outside `0..Integer.MAX_VALUE` is rejected with a
  `FieldReadException` before any buffer is allocated (issue 15), and a configurable
  maximum (`setMaxFixedStringBytes(int)`, default `Integer.MAX_VALUE`) lets a loader over
  untrusted input reject even a near-`Integer.MAX_VALUE` length before it exhausts the heap.
- Allocation guards: the sized array readers allocate the whole array — and a fixed-size
  `String` its buffer — from a count taken from the stream. Before anything is allocated
  the loader rejects a count that could never succeed with a `FieldReadException` instead of
  an `OutOfMemoryError`: a length the JVM refuses (above `Integer.MAX_VALUE - 2`, the
  largest array length it allocates) or one that needs more memory than the JVM maximum
  heap. For untrusted input an optional element limit can be set on top:
  `setMaxContainerElements(long)` (default `GenericLoader.DEFAULT_MAX_CONTAINER_ELEMENTS`,
  no limit) caps every sized container — arrays, lists and maps alike.
- Nested structure classes are instantiated recursively through their no-argument
  constructor, which comes from `MemberCache.noArgConstructor` — one value per class, at
  most one computation per racing thread — and is reused by every further nested instance
  (loader performance plan, stage B); the loader clones itself over the
  same `DataInput`, so the stream position is shared. `GenericLoader` implements `Cloneable`
  and `clone()` delegates to `super.clone()`, so the clone keeps the runtime class of the
  loader — a subclass with overridden read methods also handles the nested structures
  (issue 11).
- Nesting depth limit (issue 02): a structure that recurses without a base case (e.g. a
  mandatory field of its own type) or an input that nests pathologically deep fails with a
  managed `FieldReadException` naming the limit ("Maximum nesting depth ... exceeded")
  instead of a `StackOverflowError`. The limit is configurable with
  `setMaxNestingDepth(int)` on the root loader before the load
  (`IllegalArgumentException` for a value below 1); the default is
  `GenericLoader.DEFAULT_MAX_NESTING_DEPTH` (256). The whole loader clone tree of one load
  shares the depth counter, and the guard also covers the recursion of a `ClassSwitcher`
  that keeps selecting new inheritors.
- Variable injection: a field annotated with `Inject` (`String fieldName()`) pulls the value
  from a getter of the current instance (or from an already injected map) and re-injects it into
  nested instances. `Inject` is `@Repeatable(InjectContainer.class)`, so one field can carry
  several injection declarations; the loader resolves a single `@Inject` and expands
  `InjectContainer.value()` (`Inject[] value()`,
  `src/main/java/annotate4j/core/bin/annotation/InjectContainer.java`), so multiple values are
  collected and injected for the same field. An injected value propagates to descendants at
  any depth without a repeated `Inject` declaration: the injection flag of a nested loader is
  initialized once from the inherited context and stays active for every field of that
  structure (issue 22 — previously the flag was reset per field, so the context was lost one
  nesting level below the `Inject` declaration). The injection map is scoped per loader
  subtree: every clone created for a nested structure or a switched inheritor receives a copy
  of the map, so values added deep in the tree stay visible to that subtree's descendants but
  do not leak back to ancestors or sideways into sibling subtrees (issue 13).
- Injection is best-effort on the receiving side: `InputStreamLoader.injectVariable` resolves
  the setter by exact value type first, then by setter name with assignability (a
  `setX(List)` accepts any `List` implementation) — once per (target class, field name,
  value class) in `MemberCache.injectionSetter`, reused by every further injection, except
  for a value class that may outlive the target class, which is resolved on every injection
  instead of being cached (which classes those are, and why, says the
  [Binary Loading Architecture](../design/01-binary-loading-architecture.md)). A key with
  no matching setter on the target class is skipped with a `WARNING` naming the field
  instead of failing the load (issue 13); during a load the WARNING is logged once per field
  name and target class of the load tree (plan task 5.2) — the first occurrence still logs,
  the repetitions for further instances of the same class added no information; a `null`
  value in the map can not be injected and is skipped the same way (its WARNING is not
  deduplicated). When several assignable setters remain and none is the most specific (their
  parameter types are incomparable, e.g. `Serializable` vs `Comparable` for a `String`
  value), the injection fails with a `ResolveException` naming the field and listing the
  candidate signatures instead of invoking an arbitrary overload — the reflection order of
  `Class.getMethods()` is not a contract (issue 27).
- Byte skipping before a field is read: a field annotated with `SkipBytes` makes the loader
  advance the stream by that many bytes before the value is read. The count comes from
  `SkipBytes.value()` (a non-zero literal), or, when `value()` is `0`, from the getter of the
  field named by `SkipBytes.fieldName()` (`String fieldName() default ""`,
  `int value() default 0`; a negative `byte`/`short` counter is read as an unsigned value
  of the width of its type, like a `ContainerSize` counter). The skip is exact
  (issue 10): the loader loops until precisely
  the configured number of bytes is consumed, falling back to reading and discarding a byte
  when the stream's `skip()` legally answers `0`, and an end of stream inside the padding
  always fails the load with a stream-EOF-marked `FieldReadException` — even in front of an
  until-EOF or zero-length container. A negative count (literal or resolved) and a broken
  counter configuration (missing getter, non-numeric value) are rejected with a
  `FieldReadException` instead of silently degrading to a zero skip.
- Dynamic subclass selection after the fields of a structural class are read: if the class
  implements `HasSubclass` (or its deprecated predecessor `HasInheritor`), the recorded field
  values are used to obtain the concrete
  subclass, the already read values of the whole hierarchy (including fields declared
  by upper superclass levels) are copied into it (`CastHelperImpl.cast`) and
  loading continues on the subclass.
- Partial instance on end of file between top-level fields: when the stream ends while a
  top-level structure is only partially read, the thrown `FieldReadException` carries the
  partially created instance via `getPartialCreatedInstance()` — either because at least one
  field was already read, or because the load continues an inheritor selected by the
  `ClassSwitcher` (the parent fields were read before the switch, so an end of stream on the
  first inheritor field is still a truncated record). A container read uses this marker (or
  the exact byte position) to tell a truncated element from the normal end of an until-EOF
  container; for the container itself the marker means truncation, not an element to keep.

## Related Documentation

### Technical Details
- [Binary Loading Architecture](../design/01-binary-loading-architecture.md) - how the annotation metadata drives reading
- [Structure Validation Design](../design/02-structure-validation.md) - checks that a structure class is loadable

### Source Files
- src/main/java/annotate4j/core/bin/loader/InputStreamLoader.java - concrete loader over an `InputStream` / `DataInput`
- src/main/java/annotate4j/core/bin/loader/GenericLoader.java - abstract base with all read helpers and self-cloning
- src/main/java/annotate4j/core/bin/loader/CountingInputStream.java - byte-counting stream wrapper for the EOF boundary decision
- src/main/java/annotate4j/core/Loader.java - `Object load() throws FieldReadException`
- src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java - builds the ordered field array
- src/main/java/annotate4j/core/bin/annotation/ContainerSize.java - container length metadata
- src/main/java/annotate4j/core/bin/utils/ContainerSizeHelper.java - `@ContainerSize` declaration rules shared with the dumper and the validator (issue 16), and the unsigned reading of counter values shared by the loader and the dumper (u1 for a `byte` counter, u2 for a `short` counter)
- src/main/java/annotate4j/core/bin/utils/GenericTypeResolver.java - generic container type argument resolution rules shared with the validators (issue 18)
- src/main/java/annotate4j/core/bin/annotation/Inject.java - value injection metadata (repeatable)
- src/main/java/annotate4j/core/bin/annotation/InjectContainer.java - container for repeated `Inject` annotations
- src/main/java/annotate4j/core/bin/annotation/StringTerminator.java - terminator byte for `String` fields
- src/main/java/annotate4j/core/bin/annotation/SkipBytes.java - number of bytes to skip before a field
- src/main/java/annotate4j/core/bin/annotation/FieldOrder.java - field ordering
- src/main/java/annotate4j/core/bin/annotation/LittleEndian.java - byte order switch
- src/main/java/annotate4j/core/HasSubclass.java - interface enabling dynamic subclass selection
  (`HasInheritor.java` is its deprecated predecessor, kept with default bridges)
- src/main/java/annotate4j/core/bin/utils/ClassSwitcherImpl.java - resolves the inheritor class
- src/main/java/annotate4j/core/bin/utils/CastHelperImpl.java - copies read field values to the inheritor
- src/main/java/annotate4j/core/bin/utils/MemberCache.java - reflection caches keyed by `Class` (shared with the dumper): the ordered field arrays, the setters of the fields, the setters of the injected values, the no-argument constructors of the classes and the getters of the fields
- src/test/java/annotate4j/core/bin/utils/MemberCacheInjectionSetterCacheTest.java - TestNG test: the setter of an injected value is resolved once per (receiver class, field name, value class) — a thousand nested instances without the setter, a thousand loads of classes that accept it, four threads injecting eight value classes into a class that accepts them, a class without the setter and an ambiguous one — an ambiguous injection throws anew on every call, every injection asks the cache for the setter of every key (a class that accepts the value, a class without a setter, a hidden value class), and a value class that may outlive the receiver (a class of another loader, a weak hidden class or an array of one) is answered without an entry
- src/test/java/annotate4j/core/bin/utils/MemberCacheSetterCacheTest.java - TestNG test: the setter of a field is resolved once per (runtime class, field) pair — one load tree, a thousand load trees, a class switch, sibling subclasses, four threads racing seven structure classes, three `Field` objects of one declaration as one key — every site that resolves a setter asks the cache for every value (every field read, and again the readers of a `String`, a nested structure, an array and a map field the loader creates, and the field copy of a class switch), and the lookup rejects a field that does not belong to the target class
- src/test/java/annotate4j/core/bin/utils/RacingRounds.java - test helper: rounds of racing threads for the concurrency tests of the core (the dumper's among them), every round released only when all threads have arrived and are spinning, so that the threads really meet on a cold key or class
- src/test/java/annotate4j/core/bin/utils/MemberCacheConstructorCacheTest.java - TestNG test: the no-argument constructor of a structure class has one value per class — at most one computation per racing thread; a thousand nested instances, a thousand class switches, four threads racing four structures — and every site that instantiates asks the cache on every use (the load of a nested structure for every nested instance, the class switch for every instance of an inheritor); a class without a no-argument constructor fails every load and every class switch with the genuine `NoSuchMethodException` cause, with the miss resolved once; an abstract class, a non-public class, a non-public constructor and a constructor that throws fail as before the cache; the lookup itself answers what `Class.getDeclaredConstructor()` answers, for a hidden class (JEP 371) included, and rejects a `null` argument
- src/test/java/annotate4j/core/bin/utils/PackagePrivateConstructorSwitchTest.java - TestNG test: the instantiation of the inheritor of a class switch stays in the class switcher — a structure switched to an inheritor with a package-private no-argument constructor loads in the package of the class switcher and would fail with an access error from a class of another package, and the frame below `Constructor.newInstance` on the stack trace of a constructor that throws is `ClassSwitcherImpl.switchClass`, which a call moved into any other class would fail
- src/test/java/annotate4j/core/bin/loader/PackagePrivateConstructorLoadTest.java - TestNG test: the instantiation of a nested structure stays in the package of the loader — a nested structure whose public class has a package-private no-argument constructor is instantiated by the loader, which would fail with an access error from a class of another package
- src/test/java/annotate4j/core/bin/loader/ConstructorCallerLoadTest.java - TestNG test: the instantiation stays in `GenericLoader.readNestedClassInstance` itself — on the stack trace of a constructor that throws, the frame below `Constructor.newInstance` is `readNestedClassInstance`, which a call moved into any other class would fail
- src/test/java/annotate4j/core/bin/loader/PackagePrivateSetterLoadTest.java - TestNG test: the invocation of a setter stays in the package of the loader — a public setter declared by a package-private class of `annotate4j.core.bin.loader` is invoked by every read that invokes a setter (a number, a `String`, a nested structure, an array, a map the loader creates, an injected value), which would fail with an access error from a class of another package
- src/test/java/annotate4j/core/tests/loader/SetterCacheMissingSetterTest.java - TestNG test: a missing setter fails every path (String, nested structure, array, Map, the field copy of a class switch) with the same message and the genuine `NoSuchMethodException` cause — thrown by the lookup itself, a distinct object per failure — and is logged at `FINE` once per field read while a pre-initialized container is filled in place
- src/test/java/annotate4j/core/tests/loader/SetterCacheReentrantLoadTest.java - TestNG test: a load re-entered on the same loader — a subclass loads the element it created with `load(element, null)` from `readContainerEntry` instead of leaving it to a clone — makes the remaining fields of the outer structure be asked for the instance of the element; the cache rejects the pair, and `readField` and `setterOf` answer with the lookup by name, uncached, exactly as the base of stage B did: the `FieldReadException` with the genuine cause or the failure at the point of use, the `FINE` line of issue 12, or a setter of the same name of the element class invoked on the element
- src/test/java/annotate4j/core/tests/loader/PreinitializedContainerContractTest.java - TestNG test: the pre-initialized container contract — in-place append without a setter, immutable containers rejected with a managed `FieldReadException`, a null getter without a setter fails fast, `dump(load(...))` coordination with the issue-06 size check (issue 28)

- src/test/java/annotate4j/core/tests/loader/ClassSwitchInjectionPreservesStreamValuesTest.java - TestNG test: a class switch does not overwrite the values a structure read from the stream, neither a field named like an injected variable nor a root field read after its `@Inject` declaration
- src/test/java/annotate4j/core/tests/loader/HostileArrayAllocationTest.java - TestNG test: a count of `Integer.MAX_VALUE` taken from the stream is a managed `FieldReadException` for a sized array and for a fixed-size `String`, not an `OutOfMemoryError`
- src/test/java/annotate4j/core/tests/loader/HostileContainerSizeTest.java - TestNG test: the allocation guards (JVM array-length limit, heap bound) and the optional element limit `setMaxContainerElements` on arrays, lists, maps, a fixed-size `String` and the whole clone tree
- src/test/java/annotate4j/core/tests/loader/GetContainerSizeBridgeTest.java - TestNG test: the deprecated `getContainerSize(Field)` bridge keeps the earlier semantics for the loader subclass of annotate4j-classfile
- src/test/java/annotate4j/core/tests/loader/ShortCounterContainerSizeTest.java - TestNG test: a `short` `@ContainerSize` / `@SkipBytes` counter is read as an unsigned short (u2) — 32768..65535 elements, the boundary `(short) -1` = 65535, the corrector added after the reinterpretation — while a `byte` counter stays an unsigned byte and a negative `int`/`long` counter stays an error
- src/test/java/annotate4j/core/tests/utils/PublicApiNullSafetyTest.java - TestNG test: `OutputStreamBuilder(null)` and the null arguments of `injectVariable` are rejected or skipped without a bare `NullPointerException`

### Related Functions
- [Binary Dumper](./02-binary-dumper.md) - the write side of the same annotation model
- [Structure Validator](./03-structure-validator.md) - validates a class before it is loaded

## Implementation Notes

Usage (entry point is the concrete loader; the root object must exist before loading):

```java
InputStreamLoader loader = new InputStreamLoader(inputStream, structureInstance);
Object structure = loader.load();
```

An optional nesting-depth limit can be set on the root loader before the load (issue 02);
without it the default `GenericLoader.DEFAULT_MAX_NESTING_DEPTH` (256) applies:

```java
loader.setMaxNestingDepth(512);
```

A maximum size in bytes for fixed-size `String` fields (`@ContainerSize`) can be set the
same way (issue 15); without it the default `GenericLoader.DEFAULT_MAX_FIXED_STRING_BYTES`
(`Integer.MAX_VALUE`) applies. For untrusted input configure a lower limit so that a
declared length near `Integer.MAX_VALUE` is rejected with a `FieldReadException` before the
buffer allocation instead of exhausting the heap:

```java
loader.setMaxFixedStringBytes(1 << 20);
```

The allocation guards run before anything is allocated. Every sized container field — an
array, a list or a map — has its declared size checked against the `maxContainerElements`
limit in `GenericLoader.checkDeclaredContainerSize(Field, Class, long, boolean)`, and for
the containers that are allocated in full before the first element is read (every sized
array) the same method calls `checkAllocatable(Field, String, long, int)` with the two
unconditional rules: `size > MAX_ALLOCATABLE_LENGTH` (`Integer.MAX_VALUE - 2`, the largest
array length the JVM allocates) and `size > maxHeapBytes() / bytesPerElement` (the division
keeps the comparison overflow-free; `bytesPerElement` is the primitive size or
`REFERENCE_BYTES` for an object array). `checkedFixedStringLength` closes the fixed-size
`String` path with the same `checkAllocatable` call. `maxHeapBytes()` returns
`Runtime.getRuntime().maxMemory()` and is `protected`, so a loader subclass — or a test —
can pin it to a fixed value. The element limit is set on the root loader before the load and
reaches the whole clone tree, exactly like `maxFixedStringBytes`:

```java
loader.setMaxContainerElements(1 << 20);
```

A sized `List`/`Map` is only subject to the limit: it grows element by element, each one
paid for with bytes of the stream, so a hostile count can not exhaust the heap there and
every previously readable size stays readable.

`GenericLoader.getContainerSize(Field f)` is a `@Deprecated` source-compatibility bridge
for loader subclasses written against the earlier API: `annotate4j-classfile`'s
`EntrySizeSupportLoader`, the one subclass of this loader outside the project, overrides
`readList` and resolves the size with it. The bridge returns the numeric size of a sized
container and the former `Long.MAX_VALUE` sentinel for an until-EOF one; new code uses
`getContainerReadSpec(Field)`, which separates the mode from the size.

Every nested-structure read (a nested field or a structure-typed container element) goes
through `GenericLoader.enterNestedStructure(Class)` / `exitNestedStructure()`: the shared
`nestingDepth` counter is incremented on enter and fails fast with
`FieldReadException("Maximum nesting depth ... exceeded while reading nested structure ...")`
once `maxNestingDepth` levels are already open, so a recursive structure without a base
case ends with the declared checked exception instead of a `StackOverflowError`. The
`InputStreamLoader` class-switch path (`loader.load(inheritor, instance)`) is guarded by
the same counter.

`InputStreamLoader.readField(Field f)` dispatches in this order: `readNumber(...)` (`null` means
the type is not numeric and falls through silently), `readContainer(f)` (array, `List`, `Map` or
`String`), then `readClassInstance(f)`. The `Method` resolved for the field comes from
`MemberCache.setter(instance.getClass(), f)`: the setter is looked up by reflection against the
runtime class of the instance once per (runtime class, `Field`) pair and reused by every
further read — in the same load tree, in a later load, from any thread — for the life of the
class (loader performance plan, stage B). The runtime class is part of the key (issue 11):
sibling subclasses may each declare their own setter for a field inherited from a common
parent, and a setter resolved for one sibling must never be handed to the other sibling reading
the same `Field`; the per-instance setter map of issue 08 is therefore gone (the
[Binary Loading Architecture](../design/01-binary-loading-architecture.md) describes the cache
and how it avoids the defects that once ruled a shared cache out). A missing setter is
tolerated at that point — it is logged at `FINE` (issue 12) — because a container field whose
getter returns an already initialized `List`/`Map` never needs one; a field whose type is not
settable fails later with `FieldReadException("Can not invoke setter for field " + f.getName()
+ ": method not found")` instead of at lookup time; a public JavaBean setter is still
mandatory for the value to be stored. Every path that needs the setter keeps failing with the
same `FieldReadException` message and the same `NoSuchMethodException` cause as without the
cache. The cache rejects a field whose declaring class is not an ancestor of the runtime
class of the instance — a pair that only a `load` re-entered on the same loader in the middle
of a structure can produce — and `readField` and `setterOf` answer the rejection with the
lookup by name, uncached, as the reads answered before the cache (see the
[Binary Loading Architecture](../design/01-binary-loading-architecture.md)).

A nested structure is instantiated by `GenericLoader.readNestedClassInstance(Class)`: the
no-argument constructor of the class, public or not, comes from
`MemberCache.noArgConstructor(Class)` — one value per class, at most one computation per
racing thread — and is reused by every further nested instance — in the same load tree,
in a later load, from any thread (loader performance plan, stage B); before the cache the
lookup ran for every nested instance of every load. The instantiation stays in the loader,
because `Constructor.newInstance` checks access against its caller. A class without a
no-argument constructor fails every load with the same
`FieldReadException("Can not instantiate new instance of ... class")` and the same
`NoSuchMethodException` cause as without the cache — the miss is a cached answer, the
failure is repeated by every load —, and an abstract class, a non-public class, a
constructor that is not public and a constructor that throws fail with the same exception
classes, messages and cause types. `ClassSwitcherImpl.switchClass` creates the inheritor of
a class switch the same way, from the same cache, and fails with the `ResolveException` of
the same text and cause when the inheritor has no no-argument constructor. What the cache
keeps alive, and why, says the
[Binary Loading Architecture](../design/01-binary-loading-architecture.md).
In `GenericLoader.readContainer` `java.util.List`, arrays, `String.class` and `java.util.Map` are
recognised; `readList` takes the element type from the field's generic parameter and
`readMap(Field f)` takes both the key and the value type, all resolved through the shared
`GenericTypeResolver` rules (issue 18): only a direct class type argument is readable, so a
raw container, a nested generic, a wildcard or a type variable fails with a
`FieldReadException` naming the class, the field and the actual unsupported `Type` — never
with an unchecked `ClassCastException`.

`GenericLoader.readMap(Field f)` mirrors `readList`: it obtains the existing map through
`ReflectionHelper.getGetter(instance.getClass(), f.getName())`, otherwise creates a `new HashMap()`
and, only in that case, stores it through the setter of the field — looked up by the field's
declared type, once per runtime class and field (`MemberCache.setter`). The setter is resolved
before the read loop starts
(issue 28): when the getter returned `null` and there is no setter to install the new
container, the load fails fast with a `FieldReadException` explaining the situation before
any pair is read from the stream. The pairs are read with
`readContainerEntry(keyClass, f)` / `readContainerEntry(valueClass, f)` — with the container
field, so a `LittleEndian` annotation on the map field applies to numeric keys and values
(issue 09), the same endianness rule as for lists and arrays.
`readList` follows the same "fill the existing list, set only when newly created" pattern,
including the fail-fast setter resolution. Both loops wrap the container mutation
(`addListElement` / `map.put`, issue 28): an immutable container returned by the getter
(`List.of()`, `Map.of()`, `Collections.unmodifiableList`, ...) raises a `FieldReadException`
naming the class, the field and the element/pair index, with the
`UnsupportedOperationException` kept as the cause — never a raw unchecked exception after a
partial read. The list loop does not call `list.add` itself: it stores every element
through `GenericLoader.addListElement(Field f, List list, Object element)` and adds the
returned number of positions to its counter, so a subclass implements multi-slot entries
(the constant-pool model of annotate4j-classfile) without copying the loop — including its
zero-progress, truncation and immutable-container handling. Inside
a container, `readContainerEntry` handles numeric scalars, `String.class` (delegating to the
private `readNullTerminatedString(byte terminator)` with terminator `0`, which reads bytes until
the terminator and decodes them as ISO-8859-1), and otherwise nested annotated classes. An
array class in the entry position (a nested array such as the `int[]` element of an `int[][]`
field or of a `List<int[]>`) is rejected with a `FieldReadException` ("nested arrays are not
supported", issue 20) instead of being routed to `readClassInstance`, which can not
instantiate array classes.

String reading lives in `GenericLoader.readString(Field f)`: both annotations are resolved with
`AnnotationHelper.getAnnotationOrNull` (`StringTerminator.class` and `ContainerSize.class`), then
one of three branches runs. With `StringTerminator` present the value is read by
`readNullTerminatedString(t.value())`, which loops on `in.readUnsignedByte()` until the
terminator byte and decodes the collected bytes as ISO-8859-1. Otherwise `ContainerSize` selects
a fixed-size read:
`new String(readByteArray(checkedFixedStringLength(f, getContainerReadSpec(f).size())), StandardCharsets.ISO_8859_1)`;
`checkedFixedStringLength(Field, long)` (issue 15) turns the resolved `long` size into the one
checked `int` length used both for the buffer allocation and for the read: a size outside
`0..Integer.MAX_VALUE` or above the configured `maxFixedStringBytes` maximum fails with a
`FieldReadException` before anything is allocated, and `readByteArray(int)` reads the buffer with
`DataInput.readFully`.
`ContainerSize.untilEof()` is rejected for `String` fields with a `FieldReadException` (a string
needs a terminator or a fixed size). With neither annotation the field defaults to a
null-terminated string (`readNullTerminatedString((byte) 0)`); `getContainerReadSpec` is not called
in this branch. When both annotations are present the terminator branch wins. The terminated
branches wrap `EOFException` in `FieldReadException` (whose `getCause()` stays the
`EOFException`); the fixed-size branch lets `readByteArray` propagate the raw `IOException`.
Both reach `readField`/`load`, where the partial-instance rule for top-level fields applies.

Loader ↔ dumper contract (issue 10): all string bytes on both sides are ISO-8859-1
(`new String(bytes, StandardCharsets.ISO_8859_1)` here, `String.getBytes` in the dumper), so
the result never depends on the platform default charset; the dumper writes the terminator
this loader expects (`StringTerminator.value()`, default `0`, none for `ContainerSize`
strings) and mirrors `SkipBytes` with zero bytes, `Map` and `long[]`, so `load(dump(x))`
reproduces `x` for all supported field types. `@LittleEndian` is honored symmetrically on
both sides (issue 09): the dumper reverses the bytes of every numeric element and this
loader reads them reversed, for primitive and boxed arrays, lists and maps, sized and
until-EOF alike. `FieldPrefix`/`FieldPostfix` are honored symmetrically too (issue 30):
wherever the dumper writes the ISO-8859-1 literal bytes — around a `String` value (prefix,
string bytes, terminator, postfix), around a nested object and around every container
element (list element, map key and value, `String[]` and object-array element) — the
loader consumes and verifies the same literals (`verifyPrefix(Field)` /
`verifyPostfix(Field)` / `verifyLiteral(String, String, Field)` in `GenericLoader`), so
prefixed fields round-trip. A literal mismatch (corrupted or foreign stream) fails with a
`FieldReadException` naming the annotation, the field and the first differing byte; a
literal truncated by the end of the stream fails with a stream-EOF-marked
`FieldReadException`, so an until-EOF container still tells its normal termination (end of
stream before the first literal byte of the next element) from a truncated element. On
numeric scalar fields and primitive numeric arrays the annotations are inert on both
sides: the dumper writes no literals there and the loader expects none.
Characters above U+00FF have no ISO-8859-1 representation — the format is byte-oriented,
one byte per char — and the dumper rejects such values with a `FieldWriteException`
(issue 13), as well as terminated strings whose encoded bytes contain the active
terminator byte, so the round-trip guarantee is: a string the dumper accepts loads back
unchanged.

`GenericLoader.getContainerReadSpec(Field f)` resolves how the elements of a container field
are read from its `ContainerSize` annotation and returns a `ContainerReadSpec` — the read
mode (`ContainerReadMode.SIZED` or `UNTIL_EOF`) plus the numeric size. The declaration
itself is first checked against the rules shared with the dumper and the validator
(`ContainerSizeHelper.checkDeclaration`, issue 16): `value() == -1` is the reserved
"not set" marker, every `value() >= 0` — including zero, an empty container — is a valid
fixed size, `value() < -1` is a configuration error, the fixed size / counter field /
until-EOF sources are mutually exclusive and `corrector()` is only allowed in the
counter-based mode. A violation fails with a `FieldReadException` before any allocation or
container loop (previously a negative fixed size produced an unchecked
`NegativeArraySizeException` for arrays and silently empty lists/maps, a zero fixed value
combined with `fieldName` silently ignored the counter, and a corrector outside the
counter-based mode was silently ignored). For a valid declaration `value()` wins when
set; otherwise the getter of the counter
field named by `fieldName()` is invoked. A counter getter may have a numeric declared
type yet still return `null` (the counter field itself is not an ordered field and was
never read): that fails with a `FieldReadException` naming the counter field, the
container field and the null value (issue 26 — previously the code fell through to
`o.getClass()` and died with an unchecked `NullPointerException`). A non-numeric
counter value raises `WrongContainerSizeFieldTypeException`, which exposes the
container field name, the actual counter type and the counter field name through its
getters and message (issue 26 — previously the constructor lost the container name, so
the message ended with "for container null"). A negative raw counter value is the
sign-extended form of an unsigned counter and is first reinterpreted with the width of the
type of the counter value, through the one rule shared with the dumper
(`ContainerSizeHelper.unsignedCounterValue(long, Number)`): a `byte`/`Byte` counter as an
unsigned byte (`raw & 0xFF`, so -56 becomes 200), a `short`/`Short` counter as an unsigned
short (`raw & 0xFFFF`, so -25536 becomes 40000); a negative counter of any other numeric
type (`int`, `long`, ...) is not reinterpreted. `corrector()` is added after this
reinterpretation, and a negative total raises
`FieldReadException("Negative container size ...")`. Behaviour change to note: the
reinterpretation used to depend on the value alone — every negative counter in the range
-1 to -255 was read as an unsigned byte whatever its type — so a `short` counter in that
range is now read as an unsigned short (-200 is 65336 elements, formerly 56), and a
negative counter of another numeric type in that range is now rejected as a negative size
instead of being read as an unsigned byte. With `untilEof() = true` — which
can not be combined with `value()`/`fieldName()`/`corrector()` — the spec carries the `UNTIL_EOF` mode (and
no meaningful size). The mode comes straight from the annotation and the numeric size never
selects the EOF semantics (issue 04): a fixed or counter size of `Long.MAX_VALUE` stays a
sized container, so an end of stream before all elements are read fails the load instead of
terminating the container, and a sized array with that size is still rejected by the
`> Integer.MAX_VALUE` check (previously `Long.MAX_VALUE` doubled as the until-EOF marker, so
such containers were silently read until the end of the stream). A container field without
the annotation at all is
a configuration error (issue 14): `getContainerReadSpec` fails fast with a `FieldReadException`
naming the field and the `untilEof` alternative (previously it silently returned
`Long.MAX_VALUE`, which made unsized lists/maps read to the end of the stream and unsized
arrays fail with a misleading size message). `readArray` rejects a size greater than
`Integer.MAX_VALUE` with a `FieldReadException` before allocating; in the `UNTIL_EOF` mode
it instead collects the elements in a growable buffer and converts them to the array type, so
until-EOF reading works uniformly for arrays, lists and maps. Before the mode branch
`readArray` also rejects a primitive component type other than `byte`/`short`/`int`/`long`
(`boolean`/`char`/`float`/`double` arrays have no stream representation, issue 20) with a
`FieldReadException` in both modes — previously a sized array of those types fell through to
the generic object-array branch, where the `(Object[]) Array.newInstance(...)` cast of a
primitive array threw an unchecked `ClassCastException`. A failure to invoke the counter
getter is wrapped in `FieldReadException("Can not invoke getter ...")` with the original
`InvocationTargetException` kept as the cause; a missing getter still
raises `WrongContainerSizeFieldException`. The same cause-preservation rule applies to
the reflective setter invocation of `readArray` and the getter invocation of `readMap`
(issue 26 — both previously dropped the cause).

Until-EOF termination is decided per element in `readList`/`readMap`/`readArray`: before each
element the loader records `streamPosition()` — the byte count of the `CountingInputStream`
wrapper that `InputStreamLoader` puts around the input stream and that all loaders of one
clone tree share. When the element read fails with a genuine stream end of file
(`isEndOfStream`), the position is compared: unchanged means the end of stream is
exactly at the element boundary and the container terminates normally; advanced means the
element was cut in half and the load fails with
`FieldReadException("Truncated stream: unexpected end of stream in the middle of element ...")`
naming the container field. When the loader was created over a raw `DataInput` without byte
counting, the partial-instance marker of the nested load is the fallback evidence of a
partially read element. A sized container never treats end of stream as normal termination:
the `FieldReadException` propagates unchanged.

The end-of-stream classification uses the `streamEof` marker of `FieldReadException`
(issue 03), set only at the actual `DataInput` read boundaries: the numeric read helpers,
`readNullTerminatedString` and the `IOException` catch of `readField` wrap a caught
`EOFException` via `GenericLoader.readFailure(String, IOException)`, and
`truncatedStreamException` keeps the marker so an outer until-EOF container still classifies
a nested truncated element as truncation. `isEndOfStream` checks only this marker and never
scans the cause chain, so an `EOFException` thrown by application code (a constructor, a
setter, an injection callback) fails the load with the original cause preserved instead of
terminating the container or being misreported as truncation.

Zero progress is rejected per element in the same loops (issue 01): after every successfully
read until-EOF element or map pair the loader compares `progressMarker()` with the value
recorded before the element — an unchanged marker means the element consumed no bytes, so it
never requests the stream and the loop would add elements forever; the load fails fast with
`FieldReadException("Element ... consumed no bytes: ...")` before the element is added.
`progressMarker()` is the `CountingInputStream` position when the stream is counted, and the
`readByteCount` counter otherwise: every read path of the loader tree (the numeric read
helpers, the array readers, `readNullTerminatedString`, and the actually skipped bytes of
`SkipBytes`) accumulates the bytes it consumed into that `long[1]` field, which `super.clone()`
shares across the whole load tree — so over a raw `DataInput`, where `streamPosition()`
returns -1, two unknown positions are never mistaken for a zero-byte read.

Skipping is resolved per field by `GenericLoader.getSkipBytes(Field f)`, called at the start of
`InputStreamLoader.readField` and applied with `skipFully(skipBytes)` only when the result is
greater than zero. `skipFully` (issue 10) loops on `in.skipBytes(remaining)` until exactly the
requested number of bytes is consumed — a single `skipBytes` call may legally skip fewer,
including `0` — and reads and discards one byte when a skip makes no progress; an end of
stream inside the padding raises an `EOFException`, which `readField` wraps into a
stream-EOF-marked `FieldReadException`, so a truncated padding is always an error. Every
skipped or discarded byte is counted into `readByteCount`. The annotation itself is cached in
the per-instance
`GenericLoader.skipBytesForField` map (`Map<Field, SkipBytes>`); a field without the annotation is
cached as a `null` value and a `containsKey` test distinguishes "not looked up yet" from "no
annotation", so the lookup costs one reflection call per field and yields `0`. A non-zero
`SkipBytes.value()` wins; `0` falls back to the getter of `fieldName()`, whose numeric result is
used as the count (a negative counter is read with the same rule as a `ContainerSize`
counter, `ContainerSizeHelper.unsignedCounterValue(long, Number)`: a `byte`/`Byte` counter
as an unsigned byte with `& 0xFF`, a `short`/`Short` counter as an unsigned short with
`& 0xFFFF`; a negative counter of any other numeric type is not reinterpreted). A negative
literal or resolved count, a missing counter getter
and a non-numeric counter value are configuration errors rejected with a `FieldReadException`
(issue 10) — never a silent zero skip; the dumper applies the same rules.

Endianness is decided per field in `GenericLoader.readContainerEntry` and
`InputStreamLoader.readField` by testing `f.getDeclaredAnnotation(LittleEndian.class)`
(centralized in `GenericLoader.isBigEndian(Field)`, issue 09); the sized primitive array
readers (`readShortArray`/`readIntArray`/`readLongArray`) take the same flag from the field,
and `readArrayUntilEof` and `readMap` pass the container field to `readContainerEntry`, so
one rule covers scalars, arrays, lists and maps.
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
specific match. The resolution lives in `MemberCache.injectionSetter(Class, String, Class)`
(src/main/java/annotate4j/core/bin/utils/MemberCache.java) and runs once per (target class,
field name, value class): the answer is reused by every further injection of any load, a
missing setter is a cached answer like any other, and an ambiguous one is resolved again and
throws again on every call. A value class that may outlive the target class is resolved on
every injection instead of being cached; which classes those are, and why the cache keeps
none of them, says the
[Binary Loading Architecture](../design/01-binary-loading-architecture.md). A key with no
matching setter — a target class is not required to implement a setter for every injected
variable — is skipped with a `WARNING` logged by `InputStreamLoader`
naming the field, so a typo in `@Inject.fieldName` is diagnosable (issue 13). On the load path
(`GenericLoader.readNestedClassInstance`) the WARNING is logged once per field name and target
class per loader tree (plan task 5.2): `readNestedClassInstance` passes the warn-once set shared
by every clone of the tree to a package-private overload of `injectVariable`, and only the first
instance of a class without the setter logs — the repetitions added no information (a
`jrt:/java.base` sweep logged about 1.7 million identical lines per load before). A direct call
of the public two-argument `injectVariable` has no load tree to share that state with, so it
warns once per pair per call. If several assignable candidates remain and none of them is the
most specific (incomparable parameter types, e.g. `Serializable` and `Comparable` both
accepting a `String` value), the lookup throws a `ResolveException` naming the field and
listing the sorted candidate signatures instead of picking the first candidate reported by
`Class.getMethods()`, whose order is not a contract (issue 27).

Only field-level annotations are read: `AnnotationHelper.getAnnotationOrNull(Field, Class)`
inspects the field itself, so annotating setters/getters has no effect.
The grammar-oriented annotations (`Terminal`, `NonterminalCount`, `EnumCount`,
`GrammarSwitch`, `SwitchSuite`, `OneOf`) previously declared in
`src/main/java/annotate4j/core/annotation/` no longer exist in the code base. The
`StringTerminator` annotation (`src/main/java/annotate4j/core/bin/annotation/StringTerminator.java`)
is the one used by `readString`.

---
*Last updated: 2026-12-11*
*Areas: annotate4j-core, annotate4j.core.bin.loader*