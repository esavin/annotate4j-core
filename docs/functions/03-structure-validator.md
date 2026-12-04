# Structure Validator Function

## Description

Checks that a Java class hierarchy is a valid structure description before it is loaded or
dumped: supported field types, unique `FieldOrder` indexes, presence of ordered fields and of
public JavaBean getters/setters, plus container size metadata correctness. A validation failure
is reported as a `ValidationException` subtype from
`annotate4j.core.validation.exceptions`.

## Key Features

- Entry point `ValidatorImpl.validate(Class clazz)` runs `SupportedTypeValidator`,
  `DuplicateFieldOrderIndexValidator` and `OrderedFieldValidator` in that order.
- `SupportedTypeValidator` — verifies that every `FieldOrder` annotation reference resolves to a
  supported type: `int`/`Integer`, `short`/`Short`, `long`/`Long`, `byte`/`Byte`, the arrays
  `int[]`, `byte[]`, `long[]`, `short[]`, `List` of a supported type, or a nested annotated
  class; a class hierarchy without any ordered field fails with `MissingOrderedFieldsException`.
  Note: `String.class` is commented out of `supportedClasses` at this commit, so a `String` field
  annotated with `FieldOrder` fails validation with `UnsupportedTypeException` even though the
  loader and the dumper handle `String` fields; the validation test data contains no `String`
  fields, so this mismatch is not exercised by `ValidatorTest`.
- `DuplicateFieldOrderIndexValidator` — rejects two fields of the same hierarchy sharing a
  `FieldOrder.index()` (`DuplicateFieldOrderIndexException`).
- `OrderedFieldValidator` — for every ordered field runs `SetterValidator`, `GetterValidator`
  and `ContainerValidator`, and follows nested field types plus every class returned by
  `HasInheritor.getInheritors()`.
- `SetterValidator` / `GetterValidator` — require a public `setXxx`/`getXxx` whose type matches
  the field (`SetterNotFoundException`, `GetterNotFoundException`).
- `ContainerValidator` — checks `ContainerSize` metadata:
  `AmbiguousContainerSizeValueException` when both `value()` and `fieldName()` are set,
  `MissingContainerSizeFieldException` when neither a field nor a getter with the named
  counter exists, `WrongContainerSizeTypeException` when the counter field type or getter
  return type is not numeric, `CounterFieldNotInitializedException` when the counter field is
  ordered after the container. The counter may be declared either as a field of the class or
  as a JavaBean getter.
- `InheritanceException` / `ValidationInstantiationException` / `ValidationIllegalAccessException`
  cover inheritor classes that cannot be instantiated or are not instances of the switched class.
- Results for processed classes are memoised in static sets (`processedClasses`,
  `supportedClasses` in `SupportedTypeValidator`), so a large hierarchy is walked once.

## Related Documentation

### Technical Details
- [Structure Validation Design](../design/02-structure-validation.md) - validator chain and traversal rules

### Source Files
- src/main/java/annotate4j/core/validation/Validator.java - `void validate(Class clazz) throws ValidationException`
- src/main/java/annotate4j/core/validation/ValidatorImpl.java - composite validator
- src/main/java/annotate4j/core/validation/SupportedTypeValidator.java - supported type traversal
- src/main/java/annotate4j/core/validation/DuplicateFieldOrderIndexValidator.java - duplicate index detection
- src/main/java/annotate4j/core/validation/OrderedFieldValidator.java - per-field visiting
- src/main/java/annotate4j/core/validation/ContainerValidator.java - container size checks
- src/main/java/annotate4j/core/validation/SetterValidator.java - setter checks
- src/main/java/annotate4j/core/validation/GetterValidator.java - getter checks
- src/main/java/annotate4j/core/validation/FieldValidator.java - abstract base holding the field
- src/main/java/annotate4j/core/validation/exceptions/ValidationException.java - base exception
- src/test/java/annotate4j/core/tests/validation/ValidatorTest.java - TestNG test over annotated sample classes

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
`DuplicateFieldOrderIndexValidator` deliberately instantiates a fresh child validator per field
type while sharing the `processedSwitches`/`processedTypes` sets through its two-argument
constructor, so nested structures each get their own index set.

Validation is reflection-only and structure-static: `SupportedTypeValidator` calls
`clazz.newInstance()` on `HasInheritor` implementations to enumerate inheritors, so those
classes need an accessible no-argument constructor.

The TestNG test `ValidatorTest` reads every class in the `data` packages of
`src/test/java/annotate4j/core/tests/validation/` and asserts that the `@CauseException`
declared on the sample class is the exception actually thrown.

---
*Last updated: 2026-12-04*
*Areas: annotate4j-core, annotate4j.core.validation*
