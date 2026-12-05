package annotate4j.core;

import annotate4j.core.bin.dump.exceptions.FieldWriteException;

/**
 * Writes an annotated object graph to a binary stream.
 *
 * <p>Null contract (issue 12): null has no stream representation — the loader has no
 * presence encoding. Implementations must reject a null root object, a null field value
 * of any supported kind, a null container ({@code List}/{@code Map}/array), a null
 * container element and a map entry with a null key or value with a
 * {@link FieldWriteException} naming the full field path, before any byte of the value is
 * written. A null must never be skipped silently (that writes fewer bytes than the loader
 * reads and desynchronizes the stream) and must never escape as an unwrapped
 * {@code NullPointerException}.
 *
 * @author Eugene Savin
 */
public interface DumpBuilder {
    void dump(Object obj) throws FieldWriteException;
}
