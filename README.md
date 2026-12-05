# annotate4j-core
The small library to process binary files annotated with compact set of annotations.

The main ideas: it is possible to describe most of binary formats with the limited number of format independent annotations and  
Java language standard data types. After that it is possible to use the abstract mechanism to load described binary files
in the memory by very common format independent loader provided in this project.

## Quick Start

### Requirements

- JDK 21 or newer.
- Maven coordinates:

```xml
<dependency>
    <groupId>annotate4j</groupId>
    <artifactId>annotate4j-core</artifactId>
    <version>1.0</version>
</dependency>
```

### Validate, dump, load

A binary record is described by an ordinary Java class: every serialized field carries a
`@FieldOrder` index (reflection does not define field order), every `List`/`Map`/array field
declares its element count with `@ContainerSize` (a fixed `value()`, a counter
`fieldName()`, or `untilEof = true`), and the values are exposed through public JavaBean
getters/setters. Validate the class once with `ValidatorImpl` before loading — unsupported
types, missing accessors, duplicate `@FieldOrder` indexes and broken `@ContainerSize`
declarations fail here, not in the middle of a stream. The loader and the dumper read and
write the streams you pass in and never close them: the streams stay caller-owned, so wrap
them in try-with-resources yourself.

The example below is compiled and executed by the documentation test
(`src/test/java/annotate4j/core/tests/docs/ReadmeQuickstartTest.java`), so it always matches
the current public API:

```java
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.ValidatorImpl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

public class Quickstart {

    /** A record: a short magic, a width counter and {@code width} big-endian int pixels. */
    public static class Bitmap {
        @FieldOrder(index = 1)
        private short magic;

        @FieldOrder(index = 2)
        private int width;

        @FieldOrder(index = 3)
        @ContainerSize(fieldName = "width")
        private List<Integer> pixels = new ArrayList<>();

        public short getMagic() {
            return magic;
        }

        public void setMagic(short magic) {
            this.magic = magic;
        }

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }

        public List<Integer> getPixels() {
            return pixels;
        }

        public void setPixels(List<Integer> pixels) {
            this.pixels = pixels;
        }
    }

    public static void main(String[] args) throws Exception {
        // 1. Validate the structure class before it is loaded: unsupported types,
        //    missing getters/setters and broken @ContainerSize declarations fail here.
        new ValidatorImpl().validate(Bitmap.class);

        // 2. Fill an instance and dump it. The dumper writes to the stream it is
        //    given and never closes it - the stream stays caller-owned.
        Bitmap bitmap = new Bitmap();
        bitmap.setMagic((short) 0x424D);
        bitmap.setWidth(3);
        bitmap.getPixels().addAll(List.of(10, 20, 30));

        byte[] data;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            new OutputStreamBuilder(out).dump(bitmap);
            data = out.toByteArray();
        }

        // 3. Load the bytes back. Wrap the stream in try-with-resources yourself:
        //    the loader reads from the given stream but never closes it.
        Bitmap loaded;
        try (ByteArrayInputStream in = new ByteArrayInputStream(data)) {
            loaded = (Bitmap) new InputStreamLoader(in, new Bitmap()).load();
        }

        if (!loaded.getPixels().equals(bitmap.getPixels()) || loaded.getMagic() != bitmap.getMagic()) {
            throw new AssertionError("round-trip failed: " + loaded.getPixels());
        }
        System.out.println("round-trip OK: " + loaded.getWidth() + " pixels " + loaded.getPixels());
    }
}
```

Loading failures are reported as the checked `FieldReadException`, dumping failures as
`FieldWriteException`, validation failures as `ValidationException` subtypes — a corrupted
stream never escapes as an unchecked reflection or collection exception.

### Supported types and limitations

Fields can be `byte`/`short`/`int`/`long` (or boxed), `String`, nested annotated classes,
arrays and `List`/`Map` containers of those types — the exact round-trip support matrix is
kept in [Annotated Binary Loader](docs/functions/01-annotated-binary-loader.md) and
[Binary Dumper](docs/functions/02-binary-dumper.md). The contracts a new user should know
up front:

- Multi-byte values are big-endian by default; `@LittleEndian` reverses the bytes of a
  numeric field or of every numeric element of a container.
- Null has no stream representation: the dumper rejects every null field value and null
  container element with a `FieldWriteException`, and a sized container whose actual count
  differs from `@ContainerSize` is rejected before the first byte of the field.
- Strings are byte-oriented ISO-8859-1 (one byte per char): characters above U+00FF are
  rejected by the dumper, and a terminated string can not contain its terminator byte.
- `@ContainerSize(untilEof = true)` reads everything up to the end of the stream, so such a
  container must be the last thing a structure reads: its highest-numbered field, with
  nothing read after the structure itself. Any other placement can be written but never
  read back, and the validator rejects it.
- `@FieldPrefix`/`@FieldPostfix` literals are written by the dumper and consumed and
  verified by the loader, so prefixed fields round-trip; a mismatching literal in the
  stream fails the load.
- A structure class must be public, and so must be every class it inherits ordered fields
  from: the loader and the dumper call its getters and setters through reflection from
  another package, which the JVM refuses for a non-public class. A field without
  `@FieldOrder` is free to be anything (a logger, a cache) — the validator never looks at
  it.
- `boolean`/`char`/`float`/`double` fields and arrays, nested arrays (`int[][]`) and
  concrete container subtypes (`ArrayList`, `HashMap`) have no stream representation and
  are rejected by the validator — declare exactly `List`/`Map` and the supported scalars.

## Documentation

The project documentation map lives in [docs/](docs/README.md):

- [Annotated Binary Loader](docs/functions/01-annotated-binary-loader.md) — load binary data into annotated Java objects
- [Binary Dumper](docs/functions/02-binary-dumper.md) — write annotated objects back to a binary stream
- [Structure Validator](docs/functions/03-structure-validator.md) — validate annotated structure classes
- [Reproducible Build and Pinned Toolchain](docs/build-reproducibility.md) — pinned Maven/JDK/plugin versions and the JAR reproducibility check
- Technical design documents — in [docs/design/](docs/design/)

The documentation is maintained together with the code: if your change adds or alters a
capability, update the docs in the same commit — see
[docs/update-documents.md](docs/update-documents.md).
