# Structure Validator Function

## Description

Checks that a Java class hierarchy is a valid structure description before it is loaded or
dumped: supported field types, unique `FieldOrder` indexes, presence of ordered fields and of
public JavaBean getters/setters, plus container size metadata correctness. A validation failure
is reported as a `ValidationException` subtype from
`annotate4j.core.validation.exceptions`.

## Key Features

- Entry point `ValidatorImpl.validate(Class clazz)` runs `SupportedTypeValidator`,
  `DuplicateFieldOrderIndexValidator`, `OrderedFieldValidator` and
  `UntilEofPlacementValidator` in that order. Validation
  is split into load and dump flavours (issue 21): `Validator.validateForLoad` (which
  `ValidatorImpl.validate` delegates to, keeping the strictest contract) additionally
  requires every nested type the loader would instantiate — a nested structure field, a
  `List`/`Map` entry, an array component — to be a concrete public class with a public
  no-arg constructor, while `Validator.validateForDump` skips that check because the dumper
  writes from an existing instance and never instantiates nested types. Both are default
  methods on `Validator` delegating to `validate`, so third-party validator
  implementations stay source-compatible.
- `SupportedTypeValidator` — verifies that every `FieldOrder` annotation reference resolves to a
  supported type: `int`/`Integer`, `short`/`Short`, `long`/`Long`, `byte`/`Byte`, `String`,
  the arrays `int[]`, `byte[]`, `long[]`, `short[]` (or an array whose component type is
  itself supported, such as `String[]`), `List` of a supported type, `Map` whose key
  and value types are both supported, or a nested annotated
  class; a class hierarchy without any ordered field fails with `MissingOrderedFieldsException`.
  The declared type of a container field must be exactly `java.util.List` or
  `java.util.Map` (issue 05): a concrete container subtype (`ArrayList`, `LinkedList`,
  `HashMap` or a user subtype) is rejected with `UnsupportedTypeException` naming the
  declaring class, the field and the type, because the loader and the dumper dispatch
  containers on the exact `List`/`Map` classes and would silently read/write such a
  field as zero bytes. The type arguments of a container field are resolved through the
  shared `GenericTypeResolver` rules (issue 18): only a direct class type argument is
  supported, so a raw `List`/`Map`, a nested generic such as `List<List<String>>`, a
  wildcard such as `List<? extends Number>` and a type variable such as `List<T>` are
  rejected with `UnsupportedTypeException` naming the declaring class, the field and the
  actual unsupported `Type` — never with an unchecked `ClassCastException`.
  An array type can never be a container entry (issue 20): an array whose component is
  itself an array (`int[][]`, `Item[][]`) and a `List`/`Map` whose element, key or value
  type is an array (`List<int[]>`, `Map<String, int[]>`) are rejected with
  `UnsupportedTypeException` naming the declaring class, the field and the array type,
  because the loader reads container entries through `readContainerEntry` /
  `readClassInstance`, which can not instantiate array classes — the same shapes the
  dumper rejects. Arrays of `boolean`/`char`/`float`/`double` stay rejected (their
  component type is not supported), matching the dumper's support matrix.
  A type graph cycle made only of mandatory edges — nested-structure fields, which are read
  unconditionally (there is no presence marker for nullable links), and superclass links —
  has no base case, so loading such a structure would never terminate: it is rejected with
  `MandatoryRecursionException` naming the cycle (issue 02). A cycle that passes through a
  container edge (a `List`/`Map`/array element type) is allowed: an empty container is a
  valid base case.
  For load validation (issue 21) every nested type that passes the structure recursion is
  additionally checked for instantiability, because the loader creates every nested object
  through the no-argument constructor of its class — what `getDeclaredConstructor()`
  answers, kept by `MemberCache.noArgConstructor` as one value per class — without
  `setAccessible`: a missing no-arg constructor or an abstract class fails with
  `ValidationInstantiationException`, a non-public constructor or a non-public class with
  `ValidationIllegalAccessException`, both naming the class before any reading starts.
  Unsupported types keep their `UnsupportedTypeException` contract (the check runs after
  the structure recursion), and a constructor that itself throws is not detectable
  statically — it stays a load-time `FieldReadException` with the
  `InvocationTargetException` cause.
- A class that declares ordered fields must be public, for load and dump validation alike:
  the loader and the dumper invoke its getters and setters through reflection from the
  library package, which the JVM rejects with an `IllegalAccessException` for a non-public
  class, however public its accessors are. Such a class — the validated root class itself,
  a nested type, or a package-private superclass that declares ordered fields — fails with
  `InaccessibleStructureClassException` naming the class. It extends
  `ValidationIllegalAccessException`, which load validation always reported for a non-public
  nested class, so existing catch blocks keep working. A non-public superclass without
  ordered fields is fine: none of its members is ever accessed.
- `DuplicateFieldOrderIndexValidator` — rejects two fields of the same hierarchy sharing a
  `FieldOrder.index()` (`DuplicateFieldOrderIndexException`). The hierarchy is traversed by
  the shared `TypeGraphWalker` (issue 19), so the check covers nested structures reached
  through `List` elements, `Map` keys/values and array components as well — before issue 19
  a `Map` was never unwrapped and a duplicate index inside a `Map` key/value type surfaced
  only at load time. Each class hierarchy gets its own index scope (a node starts with a
  copy of its superclass scope), so unrelated nested classes never share indexes, and all
  state is local to one `validate()` call, so a validator instance can be reused and a
  failed validation does not pollute the next one. Container type arguments are resolved
  through the same shared `GenericTypeResolver` rules
  (issue 18), so an unresolvable container generic is rejected with
  `UnsupportedTypeException` instead of an unchecked `ClassCastException`.
- `OrderedFieldValidator` — for every ordered field (a field carrying `@FieldOrder`)
  runs `SetterValidator` (skipped for
  `List`/`Map` container fields, issue 28), `GetterValidator`
  and `ContainerValidator`, and follows nested field types plus every class returned by
  `HasSubclass.getSubclasses()`. The traversal is driven by the shared `TypeGraphWalker`
  (issue 19): nested structures are visited wherever they appear — as ordinary field types,
  as `List` elements, as `Map` keys/values and as array components — so the accessor checks
  cover every type the loader can reach; before issue 19 only `List` was unwrapped and a
  missing getter/setter inside a `Map` key/value or array component type surfaced only at
  read time. A field without `@FieldOrder` is not validated at all: it takes no part in the
  binary layout, the loader and the dumper never read or write it, and neither its type nor
  the generic shape of a container is checked — an `Object`, a `Collection`, a `Set`, a
  `List<List<String>>` or a JDK type such as a `Logger` is a legal helper field.
  `List` is the only supported collection container, and
  only with the exact declared type `java.util.List`: an ordered field whose type is a
  `Collection` but not exactly `List` (e.g. `Set`, `ArrayList`) or a `Map` subtype that is
  not exactly `Map` (e.g. `HashMap`) fails with
  `UnsupportedTypeException`, and the element type of a `List` field is resolved from the
  field's generic type through the shared `GenericTypeResolver` (issue 18), so a raw
  `List`, a nested generic such as `List<List<String>>`, a wildcard and a type variable
  are all rejected with `UnsupportedTypeException` as well.
- `SetterValidator` / `GetterValidator` — require a public `setXxx`/`getXxx` whose type matches
  the field (`SetterNotFoundException`, `GetterNotFoundException`). A `List`/`Map` container
  field is exempt from the setter requirement (issue 28): the loader fills the container
  returned by the getter in place (append semantics) and never calls a setter for it, so such
  a structure is loadable without a setter and is accepted uniformly by the load and dump
  validation contracts; the setter is needed only when the getter returns `null` at load
  time, which the loader reports with a managed `FieldReadException` before reading the
  container. Every other field type still requires a setter.
- `UntilEofPlacementValidator` — an `@ContainerSize(untilEof = true)` container has no
  size: it consumes everything up to the end of the stream, so it can only be the last
  thing a structure reads. A placement where something is still read after it can never be
  loaded — the structure dumps fine and `load(dump(x))` fails with an unexpected end of
  stream — and is rejected with `MisplacedUntilEofException` naming the class, the field
  and what is never read: an until-EOF container that is not the ordered field with the
  greatest `FieldOrder.index()` of its hierarchy; the same through a class switch, when a
  `HasSubclass` structure ends with an until-EOF container and a subclass declares ordered
  fields of its own; and an until-EOF container inside a nested structure that is not the
  last field of its parent, or inside a container element type. A nested structure ending
  with an until-EOF container is legal when it is the last field of its parent, which is
  the last field of its own parent, and so on up to the validated root. The rule holds for
  load and dump validation alike.
- `ContainerValidator` — checks `ContainerSize` metadata:
  `MissingContainerSizeException` when a container field (`List`, `Map` or array) carries no
  `ContainerSize` annotation at all (issue 14 — the number of elements is unknown, so the
  structure is not loadable; declare a fixed size, a counter field, or `untilEof = true`).
  The declaration rules are shared with the loader and the dumper through
  `ContainerSizeHelper.checkDeclaration` (issue 16): `value() == -1` is the reserved
  "not set" marker, every `value() >= 0` — including zero, an empty container — is a valid
  fixed size, and exactly one of the fixed size / counter field / until-EOF sources must be
  declared: they are mutually exclusive, and an annotation naming none of them
  (`value() == -1`, an empty `fieldName()`, `untilEof() == false`) is a configuration error
  too. Violations raise `InvalidContainerSizeException` when `value() < -1`,
  `AmbiguousUntilEofException` when `untilEof = true` is combined with `value()`,
  `fieldName()` or `corrector()`, `UnsupportedTypeException` when `untilEof = true` is put
  on a non-container field, `AmbiguousContainerSizeValueException` when a fixed `value()`
  (any value except -1, zero included) is combined with `fieldName()`,
  `InvalidContainerSizeCorrectorException` when a non-zero `corrector()` is combined with a
  fixed `value()` (the corrector applies only to the counter-based mode), and
  `MissingContainerSizeSourceException` when the annotation names no size source at all.
  A `String` field can not carry both `@ContainerSize` and `@StringTerminator`
  (`AmbiguousStringSizeException`): the loader reads the value up to the terminator and
  ignores the declared size, while the dumper enforces that size, so exactly one of the two
  must be declared.
  `MissingContainerSizeFieldException` when neither a field nor a getter with the named
  counter exists, `WrongContainerSizeTypeException` when the counter field type or getter
  return type is not numeric, `CounterFieldNotInitializedException` when the counter field is
  ordered after the container. The counter may be declared either as a field of the class or
  as a JavaBean getter.
- `InheritanceException` / `ValidationInstantiationException` / `ValidationIllegalAccessException`
  cover inheritor classes that cannot be instantiated or are not instances of the switched
  class, plus — for load validation (issue 21) — nested types the loader can not
  instantiate (no no-arg constructor, an abstract class, a non-public constructor or class).
  `InaccessibleStructureClassException` (a `ValidationIllegalAccessException`) reports a
  non-public class whose accessors the loader or the dumper would have to invoke.
- Results for successfully validated classes are memoised in per-call sets
  (`processedClasses`, `supportedClasses` in `SupportedTypeValidator`'s `ValidationRun`),
  so a large hierarchy is walked once per `validate()` call; a failed validation is not
  memoised and fails again on retry. All mutable traversal state is created fresh by every
  top-level `validate()` call (issue 24), so the public validator implementations —
  `SupportedTypeValidator`, `DuplicateFieldOrderIndexValidator`, `OrderedFieldValidator` —
  are safely reusable, sequentially and in parallel, and a failed validation never
  pollutes a later call on the same instance.

## Related Documentation

### Technical Details
- [Structure Validation Design](../design/02-structure-validation.md) - validator chain and traversal rules

### Source Files
- src/main/java/annotate4j/core/validation/Validator.java - `void validate(Class clazz) throws ValidationException` plus the `validateForLoad` / `validateForDump` default methods (issue 21)
- src/main/java/annotate4j/core/validation/ValidatorImpl.java - composite validator
- src/main/java/annotate4j/core/validation/TypeGraphWalker.java - shared recursive type graph walker used by the validators (issue 19)
- src/main/java/annotate4j/core/validation/SupportedTypeValidator.java - supported type traversal
- src/main/java/annotate4j/core/validation/DuplicateFieldOrderIndexValidator.java - duplicate index detection
- src/main/java/annotate4j/core/validation/OrderedFieldValidator.java - per-field visiting
- src/main/java/annotate4j/core/validation/UntilEofPlacementValidator.java - until-EOF placement checks
- src/main/java/annotate4j/core/validation/ContainerValidator.java - container size checks
- src/main/java/annotate4j/core/bin/utils/ContainerSizeHelper.java - `@ContainerSize` declaration rules shared with the loader and the dumper (issue 16)
- src/main/java/annotate4j/core/bin/utils/GenericTypeResolver.java - generic container type argument resolution rules shared with the loader (issue 18)
- src/main/java/annotate4j/core/bin/utils/MemberCache.java - the cache of the no-argument constructors of the loader, one value per class: the loader creates a nested object through the constructor it answers, which is what the check for instantiability requires (issue 21)
- src/main/java/annotate4j/core/validation/SetterValidator.java - setter checks
- src/main/java/annotate4j/core/validation/GetterValidator.java - getter checks
- src/main/java/annotate4j/core/validation/FieldValidator.java - abstract base holding the field
- src/main/java/annotate4j/core/validation/exceptions/ValidationException.java - base exception
- src/main/java/annotate4j/core/validation/exceptions/InaccessibleStructureClassException.java - a non-public structure class whose accessors the loader or the dumper would have to invoke
- src/main/java/annotate4j/core/validation/exceptions/MissingContainerSizeSourceException.java - a `@ContainerSize` without any size source
- src/main/java/annotate4j/core/validation/exceptions/AmbiguousStringSizeException.java - a `String` field with both `@ContainerSize` and `@StringTerminator`
- src/main/java/annotate4j/core/validation/exceptions/MisplacedUntilEofException.java - an until-EOF container that is not the last thing read from the stream
- src/test/java/annotate4j/core/tests/validation/ValidatorTest.java - TestNG test over annotated sample classes
- src/test/java/annotate4j/core/tests/validation/MapValidationTest.java - TestNG test: a `Map` field with an ordinary setter passes validation
- src/test/java/annotate4j/core/tests/validation/UntilEofPlacementValidationTest.java - TestNG test: an until-EOF container followed by a field, placed in a nested structure or container element that is not last, or before the fields of a switched subclass is rejected; a chain of last fields, a sized container followed by a trailer and a null `getSubclasses()` result stay accepted
- src/test/java/annotate4j/core/tests/validation/OrderedFieldValidatorTest.java - TestNG test: a non-annotated `Object` field passes validation, non-`List` collections and nested `List` generics are rejected
- src/test/java/annotate4j/core/tests/validation/ConcreteCollectionTypeValidationTest.java - TestNG test: concrete container subtypes (`ArrayList`, `LinkedList`, `HashMap`, user subtypes) are rejected, exact `List`/`Map` stay accepted (issue 05)
- src/test/java/annotate4j/core/tests/validation/GenericTypeResolutionValidationTest.java - TestNG test: raw/nested/wildcard/type-variable container generics are rejected with `UnsupportedTypeException` through `ValidatorImpl` (issue 18)
- src/test/java/annotate4j/core/tests/validation/NestedContainerTraversalValidationTest.java - TestNG test: missing accessors and duplicate indexes in `Map`/array nested types are detected before reading, nested `FieldOrder` scopes stay independent, cyclic container types terminate, failed validations repeat (issue 19)
- src/test/java/annotate4j/core/tests/validation/ContainerSizeDeclarationValidationTest.java - TestNG test: the `@ContainerSize` declaration rules — zero is a valid fixed size, values below -1, fixed+counter combinations and a misplaced corrector are rejected (issue 16)
- src/test/java/annotate4j/core/tests/validation/UnsupportedArrayFormValidationTest.java - TestNG test: arrays as container entries (`int[][]`, `Item[][]`, `List<int[]>`, `Map<String, int[]>`) and `boolean`/`char`/`float`/`double` arrays are rejected, supported primitive and nested-class arrays stay accepted (issue 20)
- src/test/java/annotate4j/core/tests/validation/NestedConstructorValidationTest.java - TestNG test: nested types without an accessible no-arg constructor (arg-only, private, non-public class, abstract) are rejected before load for nested fields and container entries; dump validation skips the check; a throwing constructor stays a load-time `FieldReadException` (issue 21)
- src/test/java/annotate4j/core/tests/validation/PreinitializedContainerValidationTest.java - TestNG test: a `List`/`Map` container field without a setter passes load and dump validation, a scalar field without a setter is still rejected (issue 28)
- src/test/java/annotate4j/core/tests/roundtrip/ContainerWithTrailerRoundTripTest.java - TestNG test: exact `List`/`Map` containers round-trip with a trailer field and the stream is consumed to its end (issue 05)

- src/test/java/annotate4j/core/tests/validation/NonOrderedFieldValidationTest.java - TestNG test: a helper field without `@FieldOrder` (a `Logger`, a `Date`, a `Throwable`, a `Boolean`, a container) does not fail the validation and the type behind it is not validated, while the same types stay rejected on an ordered field
- src/test/java/annotate4j/core/tests/validation/NonPublicStructureValidationTest.java - TestNG test: a non-public structure class is rejected as the validated root (load and dump), as a nested type and as a superclass that declares ordered fields; a non-public superclass without ordered fields stays accepted
- src/test/java/annotate4j/core/tests/validation/ContainerDeclarationAmbiguityValidationTest.java - TestNG test: a `String` field with both `@ContainerSize` and `@StringTerminator` and a `@ContainerSize` without a size source are rejected by the validator, the loader and the dumper; every real size source stays consistent
- src/test/java/annotate4j/core/tests/validation/MissingOrderedFieldsMessageTest.java - TestNG test: `MissingOrderedFieldsException` carries a message naming the class and the superclass chain

### Related Functions
- [Annotated Binary Loader](./01-annotated-binary-loader.md) - consumer of validated structures
- [Binary Dumper](./02-binary-dumper.md) - also relies on getters/setters checked here

## Implementation Notes

```java
Validator v = new ValidatorImpl();
v.validate(clazz);
```

`OrderedFieldValidator` is an explicit visitor: its `internalValidate(Class clazz, Field field)`
instantiates the per-field validators, which is the extension point for additional field checks.
Both `OrderedFieldValidator` and `DuplicateFieldOrderIndexValidator` traverse the type graph
through the shared `TypeGraphWalker` (issue 19): the walker unwraps every ordered field
(carrying `@FieldOrder`) with `TypeGraphWalker.nestedTypes(Field)` (array component, `List`
element, `Map` key and value, or the declared type) and skips every other field, visits each
reachable class once with a visited-set cycle guard, walks
the superclass chain before the node itself, and enumerates `HasSubclass` subclasses.
`DuplicateFieldOrderIndexValidator` keys its `FieldOrder` index scopes by the visited node — a
node starts with a copy of its superclass scope, so nested structures each get their own index
set while a superclass chain shares one — and keeps all state local to a single `validate()`
call.

Validation is reflection-only and structure-static: `SupportedTypeValidator` calls
`clazz.getDeclaredConstructor().newInstance()` on `HasSubclass` implementations to enumerate
subclasses, so those classes need an accessible no-argument constructor. For load validation
(issue 21) the same requirement is checked statically — without instantiating — for every
nested type the loader would create (`checkNoArgConstructor`): a public no-arg constructor
on a public concrete class, reported as `ValidationInstantiationException` /
`ValidationIllegalAccessException` naming the class. `Validator.validateForDump` skips the
check, because dumping never instantiates nested types.

The public-class requirement is not tied to instantiation and holds for both flavours:
`SupportedTypeValidator.doValidate` checks `Modifier.isPublic` for every class that
declares ordered fields once everything else about it validated fine — the validated root
class and every nested type under `validateForLoad` and `validateForDump` alike — because
both the loader and the dumper invoke the accessors of such a class.

The TestNG test `ValidatorTest` reads every class in the `data` packages of
`src/test/java/annotate4j/core/tests/validation/` and asserts that the `@CauseException`
declared on the sample class is the exception actually thrown.

---
*Last updated: 2026-12-11*
*Areas: annotate4j-core, annotate4j.core.validation*
