# annotate4j-core
The small library to process binary files annotated with compact set of annotations.

The main ideas: it is possible to describe most of binary formats with the limited number of format independent annotations and  
Java language standard data types. After that it is possible to use the abstract mechanism to load described binary files
in the memory by very common format indenpendent loader provided in this project.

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

