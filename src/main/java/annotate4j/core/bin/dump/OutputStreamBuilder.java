package annotate4j.core.bin.dump;

import annotate4j.core.DumpBuilder;
import annotate4j.core.annotation.FieldPostfix;
import annotate4j.core.annotation.FieldPrefix;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ContainerSizeHelper;
import annotate4j.core.bin.utils.FieldsBuilder;
import annotate4j.core.bin.utils.MemberCache;
import annotate4j.core.bin.utils.ReflectionHelper;

import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Map;

/**
 * Writes an annotated object graph to a {@code DataOutput}, mirroring the loader field by
 * field so that {@code load(dump(x))} reproduces {@code x} (issue 10).
 *
 * <p>String encoding contract: every string is written as ISO-8859-1 bytes (one byte per
 * char), symmetric with the loader's decoding and independent of the platform default
 * charset. A {@code String} field is followed by the terminator byte the loader expects:
 * the {@link StringTerminator} value when the field carries that annotation, the default
 * {@code 0} otherwise. A {@link ContainerSize} string field is written as-is with no
 * terminator; its encoded byte length is verified against the declared size before the
 * first byte is written (issue 14 — a mismatch is rejected, never padded or truncated),
 * so the stream stays in sync. String elements of lists, arrays and maps
 * are always written with the {@code 0} terminator because the loader reads them as
 * null-terminated.
 *
 * <p>String representability (issue 13): a terminated string whose ENCODED bytes contain
 * the active terminator byte can not be read back — the loader stops at the first
 * terminator byte and everything after it desynchronizes the stream — so it is rejected
 * with a {@link FieldWriteException} naming the field path, in every string position
 * (field, {@code String[]} element, {@code List<String>} element, string map key/value).
 * The check runs on the encoded bytes, because encoding can introduce the terminator byte
 * (e.g. U+00E4 encodes to {@code 0xE4}). Encoding uses the strict policy — a
 * {@code CharsetEncoder} with {@code CodingErrorAction.REPORT} — so a character with no
 * ISO-8859-1 representation (above U+00FF) is rejected with a {@link FieldWriteException}
 * instead of being silently replaced and lost. A {@link ContainerSize} string has no
 * active terminator (the loader reads it by fixed length), so any Latin-1 byte, including
 * NUL, is representable there; values that must contain arbitrary bytes need such a
 * length-prefixed representation.
 *
 * <p>Sized containers (issue 06): before the first byte of a {@code @ContainerSize}-sized
 * {@code List}/{@code Map}/array field is written — including its {@code SkipBytes} padding —
 * the actual element count ({@code size()}/array length, counting null elements) is compared
 * with the size the loader will read, computed with the same algorithm as
 * {@code GenericLoader.getContainerReadSpec} (fixed value, or counter field with the
 * unsigned reinterpretation of the width of the counter's type and the corrector). A
 * mismatch fails the dump with a {@link FieldWriteException} naming the field, the
 * expected and the actual count, instead of silently desynchronizing the stream.
 * Until-EOF containers have no declared size and are written as-is.
 *
 * <p>Null handling (issue 12): null has no stream representation — the loader has no
 * presence encoding — so EVERY null is rejected with a {@link FieldWriteException} before
 * any byte of the value is written: a null root object, a null field value of any
 * supported kind (boxed scalar, {@code String}, nested structure, {@code List}/
 * {@code Map}/array), a null element of a list, a map or a {@code String}/object array,
 * and a map entry with a null key or value. The exception names the full field path,
 * including nested fields and container indices (e.g. {@code inner.values[2]}). Nothing
 * is skipped silently (a silent skip wrote fewer elements than declared and desynchronized
 * the loader) and no null escapes as an unwrapped {@code NullPointerException}. Because a
 * null value is rejected before any prefix/postfix/value byte, no prefix or postfix is
 * ever written for a null value, which makes the {@code skipIfFieldNull()} flags of
 * {@link FieldPrefix}/{@link FieldPostfix} inert under this contract.
 *
 * <p>A field annotated with {@link SkipBytes} is preceded by the configured number of zero
 * bytes (the literal {@code value()}, or the counter field's value), mirroring the loader's
 * skip.
 *
 * <p>Arrays of objects (annotated structure classes or boxed numbers) are written element
 * by element through the same mechanism as {@code List} elements, mirroring the loader's
 * {@code readArray} / {@code readContainerEntry} path. Two array shapes have no stream
 * representation and are rejected with {@link FieldWriteException} instead of being
 * silently written as zero bytes: arrays of {@code boolean}/{@code char}/{@code float}/
 * {@code double} (the loader reads only byte/short/int/long numbers, strings and nested
 * class instances) and arrays as container elements, i.e. nested arrays such as
 * {@code Item[][]} or {@code List<Item[]>} (the loader can not instantiate array classes).
 *
 * <p>Unsupported values are never written as zero bytes (issue 07): a field whose declared
 * type is a scalar with no stream representation ({@code boolean}/{@code char}/
 * {@code float}/{@code double} and their boxes, or an enum), a nested value whose runtime
 * class declares no {@code @FieldOrder} fields (an arbitrary object, a concrete container
 * subtype, ...) and a bare root object that is neither a supported number
 * ({@code Byte}/{@code Short}/{@code Integer}/{@code Long}) nor a structure with
 * {@code @FieldOrder} fields are all rejected with a {@link FieldWriteException} instead
 * of a silently successful empty write.
 *
 * <p>Endianness (issue 09): {@code @LittleEndian} is honored on both sides with one rule —
 * scalar {@code short}/{@code int}/{@code long} fields, primitive and boxed numeric arrays,
 * numeric list elements and numeric map keys/values are byte-reversed element-wise, sized
 * and until-EOF containers alike; {@code byte} and non-numeric positions have no byte order
 * and the annotation is a no-op there. {@code FieldPrefix} / {@code FieldPostfix} are
 * symmetric too (issue 30): the loader consumes and verifies the same ISO-8859-1 literals
 * around every string value, nested object and container element this builder writes them
 * for, so prefixed fields round-trip; on numeric scalar fields and primitive numeric
 * arrays neither side processes the annotations.
 *
 * <p>Getters (loader performance plan, stage B): the value of a field is read through
 * the public JavaBean getter of the field, resolved against the runtime class of the
 * instance once per (runtime class, field) pair by {@code MemberCache.getter(Class,
 * Field)} and reused by every further dump — by the writers of every field kind and by
 * the size check of a sized container, which reads the value before its writer does.
 * The getter of a counter field is looked up by its name and is not cached. The
 * invocation stays in this builder: {@code Method.invoke} checks access against its
 * caller, so a public getter of a class that only the package of this builder can
 * access is invocable here and nowhere else. A missing getter fails every dump with the
 * exception of a repeated lookup as its cause. The cache rejects a field whose declaring
 * class is not an ancestor of the runtime class of the instance — which arises when {@code instance} is replaced in the middle of a dump, in
 * practice by a {@code dump} re-entered on this very builder; a nested value is
 * written by a child builder — and such a pair is answered by the lookup by name,
 * uncached, as every site answered before the cache (see {@link #getterOf(Field)}).
 *
 * @author Eugene Savin
 */
public class OutputStreamBuilder implements DumpBuilder, Cloneable {
    private DataOutput out;
    private Object instance;
    /**
     * Dotted path of the field whose value this builder is writing (issue 12), empty at
     * the root; a nested builder inherits the path of the field or container element it
     * was created for, so a null rejection can name the full field path.
     */
    private String fieldPathPrefix = "";

    /**
     * Creates a builder that writes to {@code out}.
     *
     * <p>The builder does not close the stream: the caller owns {@code out} and is
     * responsible for closing it (e.g. with try-with-resources).
     *
     * @param out the stream to write to; owned and closed by the caller
     * @throws NullPointerException if {@code out} is {@code null} - the same contract as
     *         {@code InputStreamLoader}; previously a null stream was only detected by a
     *         bare {@code NullPointerException} on the first write, after the dump had begun
     */
    public OutputStreamBuilder(OutputStream out) {
        this.out = new DataOutputStream(Objects.requireNonNull(out, "output stream must not be null"));
    }

    protected OutputStreamBuilder(DataOutput out){
        this.out = out;
    }

    public void dump(Object obj) throws FieldWriteException {
        this.instance = obj;
        if (instance == null) {
            // issue 12: null has no stream representation - reject loudly instead of
            // silently writing zero bytes, which would desynchronize the loader
            throw new FieldWriteException("Can not dump null: null has no stream representation"
                    + " (the loader has no presence encoding), so it is rejected instead of"
                    + " silently writing zero bytes (the issue-12 null contract)");
        }
        try {
            if (writeNumber()) {
                return;
            }
        } catch (IOException e) {
            throw new FieldWriteException("Can not write variable of class " + instance.getClass().getName(), e);
        }
        Field[] fields = FieldsBuilder.buildFields(instance, new Object());
        if (fields.length == 0) {
            // issue 07: a bare root object that is neither a supported number (handled by
            // writeNumber() above) nor a structure with @FieldOrder fields has no stream
            // representation - reject loudly instead of silently writing zero bytes
            throw new FieldWriteException("Can not dump object of class " + instance.getClass().getName()
                    + ": the class declares no @FieldOrder fields and the value is not a supported"
                    + " bare number (Byte/Short/Integer/Long), so there is nothing to write");
        }
        for (int i = 0; i < fields.length; i++) {
            Field f = fields[i];
            try {
                writeField(f);
            } catch (NoSuchMethodException e) {
                throw new FieldWriteException("Cannot find getter for " + f.getName() + " in class " + instance.getClass().getName(), e);
            } catch (IllegalAccessException e) {
                throw new FieldWriteException("Wrong access flag for getter of " + f.getName() + " field in class " + instance.getClass().getName(), e);
            } catch (InvocationTargetException e) {
                throw new FieldWriteException("Getter of " + f.getName() + " in class " + instance.getClass().getName() + " threw an exception", e);
            } catch (IOException e) {
                throw new FieldWriteException("Can not write field " + f.getName() + " of class " + instance.getClass().getName(), e);
            }
        }
    }

    private boolean writeNumber() throws IOException {

        if (!(instance instanceof Number)) {
            return false;
        }

        if (instance instanceof java.lang.Long) {
            writeLong();
            return true;
        }

        if (instance instanceof java.lang.Integer) {
            writeInt();
            return true;
        }
        if (instance instanceof java.lang.Short) {
            writeShort();
            return true;
        }

        if (instance instanceof java.lang.Byte) {
            writeByte();
            return true;
        }
        return false;
    }

    private void writeField(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        checkContainerSize(f);
        writeSkipBytes(f);
        boolean b;

        b = writeNumber(f);

        if (!b) {
            b = writeContainer(f);
        }
        if (!b) {
            b = writeString(f);
        }

        if (!b) {
            b = writeClassInstance(f);
        }
        if (!b) {
            throw new FieldWriteException("Can not write field " + f.getName() + ", type: " + f.getType().getName() + " of class " + instance.getClass().getName());

        }
    }

    private boolean writeNumber(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Class fieldType = f.getType();
        boolean bigEndian = isBigEndian(f);
        if (fieldType.equals(int.class) || fieldType.equals(Integer.class)) {
            writeInt(f, bigEndian);
            return true;
        }
        if (fieldType.equals(short.class) || fieldType.equals(Short.class)) {
            writeShort(f, bigEndian);
            return true;
        }

        if (fieldType.equals(byte.class) || fieldType.equals(Byte.class)) {
            writeByte(f);
            return true;
        }
        if (fieldType.equals(long.class) || fieldType.equals(Long.class)) {
            writeLong(f, bigEndian);
            return true;
        }
        return false;
    }

    private boolean isBigEndian(Field f) {
        return f.getDeclaredAnnotation(LittleEndian.class) == null;
    }

    private void writeByte() throws IOException {
        Byte b = (Byte) instance;
        out.writeByte(b.intValue());


    }

    private void writeShort() throws IOException {
        Short b = (Short) instance;
        out.writeShort(b.intValue());


    }

    private void writeLong() throws IOException {
        Long l = (Long) instance;
        out.writeLong(l.longValue());
    }

    private void writeInt() throws IOException {
        Integer i = (Integer) instance;
        out.writeInt(i.intValue());
    }

    private void writeByte(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        Byte b = (Byte) m.invoke(instance);
        if (b == null) {
            // issue 12: reject before writing instead of an unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        out.writeByte(b.intValue());


    }

    private void writeShort(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        Short b = (Short) m.invoke(instance);
        if (b == null) {
            // issue 12: reject before writing instead of an unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        if (!bigEndian) {
            b = Short.reverseBytes(b);
        }
        out.writeShort(b.intValue());
    }

    private void writeLong(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        Long l = (Long) m.invoke(instance);
        if (l == null) {
            // issue 12: reject before writing instead of an unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        if (!bigEndian) {
            l = Long.reverseBytes(l);
        }
        out.writeLong(l);
    }

    private void writeInt(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        Integer i = (Integer) m.invoke(instance);
        if (i == null) {
            // issue 12: reject before writing instead of an unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        if (!bigEndian) {
            i = Integer.reverseBytes(i);
        }
        out.writeInt(i.intValue());
    }

    private boolean writeString(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Class fieldType = f.getType();
        if (fieldType.equals(String.class)) {
            Method m = getterOf(f);
            String s = (String) m.invoke(instance);
            if (s == null) {
                // issue 12: reject before the prefix, the value and the postfix
                throw nullValue("field " + fieldPath(f));
            }
            // issue 13: encode and check before the prefix, so a rejected value writes
            // none of its bytes
            byte[] bytes = encodeString(s, fieldPath(f));
            Integer terminator = stringTerminatorOf(f);
            if (terminator != null) {
                checkTerminatorAbsent(bytes, terminator, fieldPath(f));
            }
            writePrefix(f);
            out.write(bytes);
            if (terminator != null) {
                out.writeByte(terminator);
            }
            writePostfix(f);
            return true;
        }
        return false;
    }

    /**
     * The terminator byte the loader expects after the string value of {@code f}: the
     * {@link StringTerminator} value when the field carries that annotation, the default
     * {@code 0} otherwise, and none ({@code null}) for a {@link ContainerSize} field,
     * which the loader reads by fixed length — so a sized string has no active terminator
     * and any Latin-1 byte, including NUL, is representable in it (issue 13).
     */
    private static Integer stringTerminatorOf(Field f) {
        StringTerminator t = AnnotationHelper.getAnnotationOrNull(f, StringTerminator.class);
        if (t != null) {
            return t.value() & 0xFF;
        }
        if (AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class) == null) {
            return 0;
        }
        return null;
    }

    /**
     * Encodes {@code s} as ISO-8859-1 with the strict issue-13 policy: a character with no
     * ISO-8859-1 representation (above U+00FF) is rejected with a
     * {@link FieldWriteException} naming the field path, instead of being silently
     * replaced by the encoder's default replacement byte — a replacement loses the value
     * and can even produce the terminator byte itself.
     */
    private byte[] encodeString(String s, String path) throws FieldWriteException {
        CharsetEncoder encoder = StandardCharsets.ISO_8859_1.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer encoded;
        try {
            encoded = encoder.encode(CharBuffer.wrap(s));
        } catch (CharacterCodingException e) {
            throw new FieldWriteException("Can not write string value for " + path + " of class "
                    + instance.getClass().getName() + ": the string contains characters that have"
                    + " no ISO-8859-1 representation (the byte-oriented format carries one byte"
                    + " per char, up to U+00FF), and the strict encoding policy rejects them"
                    + " instead of silently replacing them and losing the value (issue 13)", e);
        }
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        return bytes;
    }

    /**
     * Issue 13: rejects a terminated string whose ENCODED bytes contain the active
     * terminator byte — the loader stops at the first terminator byte, so the value could
     * not be read back and everything after it would desynchronize the stream. The check
     * runs on the encoded bytes, not on the chars, because encoding can introduce the
     * terminator byte (e.g. U+00E4 encodes to {@code 0xE4}, which may be the
     * {@code @StringTerminator} value).
     */
    private void checkTerminatorAbsent(byte[] bytes, int terminator, String path) throws FieldWriteException {
        for (byte b : bytes) {
            if ((b & 0xFF) == terminator) {
                throw new FieldWriteException("Can not write string value for " + path + " of class "
                        + instance.getClass().getName() + ": the ISO-8859-1 encoding of the string"
                        + " contains the terminator byte 0x"
                        + Integer.toHexString(terminator).toUpperCase()
                        + " that terminates the value on load, so the stream could not be read back"
                        + " (the loader would stop at the embedded terminator and desynchronize);"
                        + " a value that must contain arbitrary bytes needs a length-prefixed"
                        + " @ContainerSize string (issue 13)");
            }
        }
    }

    /**
     * Writes the configured number of zero bytes before the field value, mirroring the
     * loader's {@code SkipBytes} handling: the literal {@code value()} wins, otherwise the
     * count is read from the getter of the field named by {@code fieldName()}.
     */
    private void writeSkipBytes(Field f) throws IOException, FieldWriteException {
        int skipBytes = getSkipBytes(f);
        for (int i = 0; i < skipBytes; i++) {
            out.writeByte(0);
        }
    }

    /**
     * Resolves the number of padding bytes for a {@code @SkipBytes} field with the same
     * rules as {@code GenericLoader.getSkipBytes} (issue 10): the literal {@code value()}
     * wins, otherwise the counter field named by {@code fieldName()} supplies the count,
     * read as an unsigned number of the width of its type when it is negative (a
     * {@code byte} counter as u1, a {@code short} counter as u2, see
     * {@link ContainerSizeHelper#unsignedCounterValue(long, Number)}). A
     * broken counter configuration — a missing getter, a non-numeric value — and a
     * negative count (literal or resolved) are configuration errors rejected with a
     * {@link FieldWriteException}, not silently degraded to a zero skip, so the dumper and
     * the loader can never disagree on the padding width.
     */
    private int getSkipBytes(Field f) throws FieldWriteException {
        SkipBytes sb = AnnotationHelper.getAnnotationOrNull(f, SkipBytes.class);
        if (sb == null) {
            return 0;
        }
        if (sb.value() != 0) {
            if (sb.value() < 0) {
                throw new FieldWriteException("Negative @SkipBytes value " + sb.value()
                        + " on field " + f.getName() + " in class " + instance.getClass().getName()
                        + ": a skip count must not be negative");
            }
            return sb.value();
        }

        String counterFieldName = sb.fieldName();
        if (counterFieldName == null || counterFieldName.length() == 0) {
            return 0;
        }

        Method getter;
        try {
            getter = ReflectionHelper.getGetter(instance.getClass(), counterFieldName);
        } catch (NoSuchMethodException e) {
            throw new FieldWriteException("Can not find getter for the @SkipBytes counter field "
                    + counterFieldName + " of field " + f.getName() + " in class "
                    + instance.getClass().getName(), e);
        }

        Object o;
        try {
            o = getter.invoke(instance);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new FieldWriteException("Can not invoke getter for field " + f.getName() + ", method "
                    + getter.getName(), e);
        }

        if (o instanceof Number) {
            Number n = (Number) o;
            int l = n.intValue();
            if (l < 0) {
                // the same unsigned reading as in GenericLoader.getSkipBytes: a negative
                // byte counter is u1, a negative short counter is u2, a negative counter of
                // any other numeric type stays negative
                long unsigned = ContainerSizeHelper.unsignedCounterValue(l, n);
                if (unsigned < 0) {
                    throw new FieldWriteException("Negative skip count " + l + " resolved from the"
                            + " @SkipBytes counter field " + counterFieldName + " of field " + f.getName()
                            + " in class " + instance.getClass().getName()
                            + ": a skip count must not be negative");
                }
                return (int) unsigned;
            }
            return l;
        }
        throw new FieldWriteException("The @SkipBytes counter field " + counterFieldName
                + " of field " + f.getName() + " in class " + instance.getClass().getName()
                + " is " + (o == null ? "null" : "a " + o.getClass().getName())
                + ", not a java.lang.Number");
    }

    /**
     * Writes the {@link FieldPrefix} bytes of the field, if any. Never invoked for a null
     * field value: since issue 12 a null value is rejected before the prefix is written,
     * so the {@code skipIfFieldNull()} flag is inert (one uniform null contract for every
     * field kind).
     */
    private void writePrefix(Field f) throws IOException {
        FieldPrefix prefix = AnnotationHelper.getAnnotationOrNull(f, FieldPrefix.class);
        if (prefix != null) {
            out.write(prefix.value().getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    /**
     * Writes the {@link FieldPostfix} bytes of the field, if any. Never invoked for a
     * null field value (see {@link #writePrefix(Field)}).
     */
    private void writePostfix(Field f) throws IOException {
        FieldPostfix postfix = AnnotationHelper.getAnnotationOrNull(f, FieldPostfix.class);
        if (postfix != null) {
            out.write(postfix.value().getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    /**
     * Issue 06: verifies the actual element count of a sized container field
     * ({@code List}/{@code Map}/array with {@code @ContainerSize}) against the number of
     * elements the loader will read, BEFORE the first byte of the field — including its
     * {@code SkipBytes} padding — is written. Without the check an oversized container
     * silently swallowed the fields after it on load, and an undersized one made the loader
     * consume the bytes of the next field. A mismatch fails the dump with a
     * {@link FieldWriteException} naming the field, the expected and the actual count.
     * Until-EOF containers have no declared size and are written as-is; a null container
     * is rejected by the field writer (the issue-12 null contract), so there is nothing to
     * compare. Null elements count toward the actual size — they must not implicitly
     * reduce it (issue-12 requirement: a size mismatch must not be masked by declaring
     * {@code @ContainerSize} equal to the number of non-null elements).
     *
     * <p>Issue 14: a sized {@code String} field goes through the same check with the byte
     * length as the actual size — the number of ISO-8859-1 bytes the string policy
     * produces (issue 13), not {@code String.length()} — because the loader reads exactly
     * the declared number of bytes. A shorter or longer value is rejected with a
     * {@link FieldWriteException} naming the field path and the expected/actual byte
     * count; nothing is padded or truncated silently. A string that can not be encoded at
     * all is rejected by the strict encoding policy before the length comparison.
     */
    private void checkContainerSize(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, FieldWriteException {
        Class fieldType = f.getType();
        boolean sizedString = fieldType.equals(String.class);
        if (!sizedString && !fieldType.equals(List.class) && !fieldType.equals(Map.class) && !fieldType.isArray()) {
            return;
        }
        ContainerSize cs = AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class);
        if (cs == null) {
            // no declared size to check against; a container without @ContainerSize is a
            // configuration error rejected by the validator (MissingContainerSizeException)
            return;
        }
        // the same declaration rules as GenericLoader.getContainerReadSpec and the
        // validator (issue 16, see ContainerSizeHelper): an invalid or contradictory
        // declaration is a configuration error, not a size mismatch, and is rejected
        // before the first byte of the field
        ContainerSizeHelper.DeclarationProblem problem = ContainerSizeHelper.checkDeclaration(cs);
        if (problem != ContainerSizeHelper.DeclarationProblem.NONE) {
            throw new FieldWriteException(
                    ContainerSizeHelper.describeProblem(problem, cs, f.getName(), instance.getClass().getName()));
        }
        if (cs.untilEof()) {
            // until-EOF containers have no declared size: the whole container is written
            return;
        }
        Method m = getterOf(f);
        Object value = m.invoke(instance);
        if (value == null) {
            // a null container is rejected by the field writer (the issue-12 null
            // contract), so there is no element count to compare
            return;
        }
        long expected = getExpectedContainerSize(f, cs);
        if (sizedString) {
            // issue 14: the loader reads exactly the declared number of bytes, so the
            // ENCODED byte length (not String.length()) must match; the strict encoder
            // rejects an unencodable value here, before any length comparison
            long actual = encodeString((String) value, fieldPath(f)).length;
            if (actual != expected) {
                throw new FieldWriteException("Fixed-size string length mismatch for field " + fieldPath(f)
                        + " of class " + instance.getClass().getName() + ": expected " + expected
                        + " byte(s) declared by @ContainerSize, actual " + actual
                        + " ISO-8859-1 byte(s); the string is rejected before its first byte is"
                        + " written so the stream can not be desynchronized, and it is neither"
                        + " padded nor truncated silently (issue 14)");
            }
            return;
        }
        long actual = actualContainerSize(value);
        if (actual != expected) {
            throw new FieldWriteException("Container size mismatch for field " + f.getName()
                    + " of class " + instance.getClass().getName() + ": expected " + expected
                    + " element(s) declared by @ContainerSize, actual " + actual
                    + "; the container is rejected before its first byte is written"
                    + " so the stream can not be desynchronized");
        }
    }

    /**
     * The number of elements the loader will read for a sized container field, computed with
     * the same algorithm as {@code GenericLoader.getContainerReadSpec}: the fixed
     * {@code value()} (including zero; the declaration checks in {@link #checkContainerSize}
     * guarantee it is not negative, issue 16), or the counter field named by
     * {@code fieldName()} read as an unsigned number of the width of its type when it is
     * negative (a {@code byte} counter as u1, {@code raw & 0xFF}; a {@code short} counter as
     * u2, {@code raw & 0xFFFF}; a negative counter of any other numeric type is not
     * reinterpreted and fails below) before {@code corrector()} is added.
     */
    private long getExpectedContainerSize(Field f, ContainerSize cs) throws FieldWriteException {
        if (cs.value() != -1) {
            return cs.value();
        }

        String counterFieldName = cs.fieldName();
        Method getter;
        try {
            getter = ReflectionHelper.getGetter(instance.getClass(), counterFieldName);
        } catch (NoSuchMethodException e) {
            throw new FieldWriteException("The getter method absent for container " + f.getName()
                    + ", ContainerSize.fieldName " + counterFieldName, e);
        }

        Object o;
        try {
            o = getter.invoke(instance);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new FieldWriteException("Can not invoke getter " + getter.getName() + ", for class "
                    + instance.getClass().getName(), e);
        }
        if (o instanceof Number) {
            Number n = (Number) o;
            // the same unsigned reading as in GenericLoader.getContainerReadSpec: a negative
            // byte counter is u1, a negative short counter is u2, a negative counter of any
            // other numeric type stays as is, so a negative one fails below
            long raw = ContainerSizeHelper.unsignedCounterValue(n.longValue(), n);
            long size;
            try {
                // overflow-safe addition (issue 17), the same rule as in
                // GenericLoader.getContainerReadSpec: a plain raw + corrector wraps around
                // and could turn a mathematically negative size into a small valid one
                size = Math.addExact(raw, cs.corrector());
            } catch (ArithmeticException e) {
                throw new FieldWriteException("Container size overflow for field " + f.getName()
                        + " in class " + instance.getClass().getName() + ": counter " + raw
                        + " + corrector " + cs.corrector() + " does not fit in a long", e);
            }
            if (size < 0) {
                throw new FieldWriteException("Negative container size " + size
                        + " for field " + f.getName() + " in class " + instance.getClass().getName());
            }
            return size;
        }
        throw new FieldWriteException("A type " + o.getClass().getName()
                + " not a java.lang.Number. ContainerSize should be a Number for container " + f.getName());
    }

    /**
     * The raw element count of a container value: {@code size()} of a {@code List}/{@code Map}
     * or the array length. Null elements are counted (issue 06): they must not implicitly
     * reduce the actual size.
     */
    private static long actualContainerSize(Object container) {
        if (container instanceof List) {
            return ((List) container).size();
        }
        if (container instanceof Map) {
            return ((Map) container).size();
        }
        return Array.getLength(container);
    }

    private boolean writeContainer(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Class fieldType = f.getType();
        if (fieldType.equals(List.class)) {
            return writeList(f);
        } else if (fieldType.equals(Map.class)) {
            return writeMap(f);
        } else if (fieldType.isArray()) {
            return writeArray(f, fieldType.getComponentType());
        }
        return false;
    }

    private boolean writeList(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        List l = (List) m.invoke(instance);
        if (l == null) {
            // issue 12: a null container is rejected before its first byte, not written
            // as zero bytes
            throw nullValue("field " + fieldPath(f));
        }
        for (int i = 0; i < l.size(); i++) {
            writeListElement(f, l, i);
        }
        return true;
    }

    /**
     * Writes the element at {@code index} of a {@code List} container field: by default the
     * element itself, through {@link #writeContainerElement(Field, Object, String)} with the
     * element path {@code field[index]}.
     *
     * <p>The dump-side counterpart of {@code GenericLoader.addListElement}. A format whose
     * stream entries do not map one-to-one to list elements overrides this method instead of
     * copying {@code writeList}: the Java constant pool, for example, keeps a
     * {@code CONSTANT_Long_info} as one object followed by a {@code null} placeholder for its
     * second position (annotate4j-classfile), and the override skips such a placeholder,
     * which otherwise hits the null contract. The clone tree keeps the runtime class of the
     * builder (see {@link #clone()}), so the override applies to nested structures as well.
     * The index and the whole list are handed over, so the override can recognize a
     * placeholder by its neighbours; anything else should be passed on to
     * {@code super.writeListElement}, which keeps the null contract and the element path in
     * the error messages.
     *
     * @param f     the {@code List} field being written
     * @param list  the list value of the field
     * @param index the position of the element in the list
     * @throws IOException         when the stream fails
     * @throws FieldWriteException when the element can not be written
     */
    protected void writeListElement(Field f, List list, int index) throws IOException, FieldWriteException {
        writeContainerElement(f, list.get(index), fieldPath(f) + "[" + index + "]");
    }

    private boolean writeMap(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        Map map = (Map) m.invoke(instance);
        if (map == null) {
            // issue 12: a null container is rejected before its first byte, not written
            // as zero bytes
            throw nullValue("field " + fieldPath(f));
        }
        int i = 0;
        Iterator iter = map.entrySet().iterator();
        while (iter.hasNext()) {
            Map.Entry entry = (Map.Entry) iter.next();
            Object key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null) {
                // issue 12: null keys/values can not be represented in the stream (the
                // loader has no null concept for map entries); the entry is rejected
                // instead of being skipped, because a silent skip shrinks the map on the
                // wire and desynchronizes a sized container
                throw nullValue((key == null ? "key" : "value") + " of entry " + i
                        + " of map field " + fieldPath(f));
            }
            writeContainerElement(f, key, fieldPath(f) + "[" + i + "].key");
            writeContainerElement(f, value, fieldPath(f) + "[" + i + "].value");
            i++;
        }
        return true;
    }

    /**
     * Writes one container element (a list element, a map key/value or an object-array
     * element) the way the loader reads it back: a {@code String} element as ISO-8859-1
     * bytes plus the null terminator ({@code readContainerEntry} always reads string
     * entries null-terminated); a {@code Byte}/{@code Short}/{@code Integer}/{@code Long}
     * element as a bare number in the byte order of the container field (issue 09:
     * {@code @LittleEndian} applies to numeric container elements, sized and until-EOF
     * alike, mirroring {@code readContainerEntry}); any other element through a child
     * builder carrying the element path. A null element is rejected with
     * {@link FieldWriteException} naming the element path (issue 12): null can not be
     * represented in the stream, and the previous silent skip wrote fewer elements than
     * the container holds and desynchronized the loader. An array element is rejected with
     * {@link FieldWriteException}: the loader reads container entries through
     * {@code readClassInstance}, which can not instantiate array classes, so writing
     * nothing would silently desynchronize the stream.
     */
    private void writeContainerElement(Field f, Object obj, String elementPath) throws IOException, FieldWriteException {
        if (obj == null) {
            // issue 12: reject the null element instead of skipping it silently
            throw nullValue("field " + elementPath);
        }
        if (obj.getClass().isArray()) {
            // the loader reads container entries through readClassInstance, which can not
            // instantiate array classes - reject loudly instead of writing nothing
            throw new FieldWriteException("Can not write array element of type " + obj.getClass().getName()
                    + " for field " + elementPath + " of class " + instance.getClass().getName()
                    + ": nested arrays are not supported");
        }
        // string container elements are read back as null-terminated strings, so the
        // encoded bytes must not contain the terminator byte (issue 13); encode and check
        // before the prefix, so a rejected value writes none of its bytes
        byte[] stringBytes = null;
        if (obj instanceof String) {
            stringBytes = encodeString((String) obj, elementPath);
            checkTerminatorAbsent(stringBytes, 0, elementPath);
        }
        writePrefix(f);
        if (stringBytes != null) {
            out.write(stringBytes);
            out.writeByte(0);
        } else if (obj instanceof Byte || obj instanceof Short || obj instanceof Integer || obj instanceof Long) {
            // numeric container elements are written with the byte order of the container
            // field (issue 09): previously they went through a cloned builder without the
            // field context and were always written big-endian, while the loader honored
            // @LittleEndian of the field
            writeContainerNumber((Number) obj, isBigEndian(f));
        } else {
            DumpBuilder builder = childBuilder(elementPath);
            builder.dump(obj);
        }
        writePostfix(f);
    }

    /**
     * Writes one numeric container element in the byte order of the container field
     * (issue 09): big-endian by default, byte-reversed for a {@code @LittleEndian}
     * container, mirroring the field writers. A {@code Byte} element has no byte order
     * and is written as-is.
     */
    private void writeContainerNumber(Number n, boolean bigEndian) throws IOException {
        if (n instanceof Long) {
            long l = n.longValue();
            if (!bigEndian) {
                l = Long.reverseBytes(l);
            }
            out.writeLong(l);
        } else if (n instanceof Integer) {
            int i = n.intValue();
            if (!bigEndian) {
                i = Integer.reverseBytes(i);
            }
            out.writeInt(i);
        } else if (n instanceof Short) {
            short s = n.shortValue();
            if (!bigEndian) {
                s = Short.reverseBytes(s);
            }
            out.writeShort(s);
        } else {
            out.writeByte(n.intValue());
        }
    }

    private boolean writeArray(Field f, Class type) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {


        if (type.equals(byte.class)) {
            return writeByteArray(f);
        }
        if (type.equals(int.class)) {
            return writeIntArray(f, isBigEndian(f));
        }
        if (type.equals(short.class)) {
            return writeShortArray(f, isBigEndian(f));
        }
        if (type.equals(long.class)) {
            return writeLongArray(f, isBigEndian(f));
        }
        if (type.equals(String.class)) {
            return writeStringArray(f);
        }
        if (type.isPrimitive()) {
            // boolean/char/float/double arrays have no stream representation: the loader
            // reads only byte/short/int/long numbers, strings and nested class instances,
            // so reject loudly instead of silently writing nothing
            throw new FieldWriteException("Can not write field " + f.getName() + ", type: "
                    + f.getType().getName() + " of class " + instance.getClass().getName()
                    + ": arrays of " + type.getName() + " are not supported");
        }
        return writeObjectArray(f);
    }

    /**
     * Writes an array of objects (annotated structure classes or boxed numbers) element by
     * element through {@link #writeContainerElement}, the same per-element mechanism
     * {@code writeList} uses, mirroring the loader's {@code readArray} /
     * {@code readContainerEntry} path, which reads every non-primitive, non-{@code String}
     * element as a nested class instance. {@code @LittleEndian} of the field applies
     * element-wise to boxed numeric elements (issue 09), exactly like to list elements. A
     * null array or a null element is rejected with {@link FieldWriteException} (the
     * issue-12 null contract — the same as for a {@code List}).
     */
    private boolean writeObjectArray(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = getterOf(f);
        Object array = m.invoke(instance);
        if (array == null) {
            // issue 12: a null container is rejected before its first byte
            throw nullValue("field " + fieldPath(f));
        }
        int length = Array.getLength(array);
        for (int i = 0; i < length; i++) {
            writeContainerElement(f, Array.get(array, i), fieldPath(f) + "[" + i + "]");
        }
        return true;
    }

    private boolean writeStringArray(Field f) throws NoSuchMethodException, InvocationTargetException, IllegalAccessException, IOException, FieldWriteException {
        Method m = getterOf(f);
        String[] array = (String[]) m.invoke(instance);
        if (array == null) {
            // issue 12: a null container is rejected before its first byte instead of an
            // unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        for (int i = 0; i < array.length; i++) {
            String s = array[i];
            if (s == null) {
                // issue 12: the same uniform contract as for a null list element - reject
                // instead of skipping the element silently
                throw nullValue("field " + fieldPath(f) + "[" + i + "]");
            }
            // string array elements are read back as null-terminated strings, so the
            // encoded bytes must not contain the terminator byte (issue 13); encode and
            // check before the prefix, so a rejected value writes none of its bytes
            byte[] bytes = encodeString(s, fieldPath(f) + "[" + i + "]");
            checkTerminatorAbsent(bytes, 0, fieldPath(f) + "[" + i + "]");
            writePrefix(f);
            out.write(bytes);
            out.writeByte(0);
            writePostfix(f);
        }
        return true;
    }

    private boolean writeByteArray(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {

        Method m = getterOf(f);
        byte[] array = (byte[]) m.invoke(instance);
        if (array == null) {
            // issue 12: a null container is rejected before its first byte instead of an
            // unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        for (int i = 0; i < array.length; i++) {
            byte b = array[i];
            out.writeByte(b);
        }
        return true;
    }

    private boolean writeShortArray(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {

        Method m = getterOf(f);
        short[] array = (short[]) m.invoke(instance);
        if (array == null) {
            // issue 12: a null container is rejected before its first byte instead of an
            // unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        for (int i = 0; i < array.length; i++) {
            short b = array[i];
            if (!bigEndian) {
                b = Short.reverseBytes(b);
            }
            out.writeShort(b);
        }
        return true;
    }

    private boolean writeIntArray(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {

        Method m = getterOf(f);
        int[] array = (int[]) m.invoke(instance);
        if (array == null) {
            // issue 12: a null container is rejected before its first byte instead of an
            // unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        for (int i = 0; i < array.length; i++) {
            int b = array[i];
            if (!bigEndian) {
                b = Integer.reverseBytes(b);
            }
            out.writeInt(b);
        }
        return true;
    }

    private boolean writeLongArray(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {

        Method m = getterOf(f);
        long[] array = (long[]) m.invoke(instance);
        if (array == null) {
            // issue 12: a null container is rejected before its first byte instead of an
            // unwrapped NullPointerException
            throw nullValue("field " + fieldPath(f));
        }
        for (int i = 0; i < array.length; i++) {
            long b = array[i];
            if (!bigEndian) {
                b = Long.reverseBytes(b);
            }
            out.writeLong(b);
        }
        return true;
    }


    /**
     * Writes a nested object field. Nested serialization is only entered for structural
     * types (issue 07): a field whose declared type is a known unsupported scalar
     * ({@code boolean}/{@code char}/{@code float}/{@code double} and their boxes, or an
     * enum) is rejected immediately with a {@link FieldWriteException} naming the field
     * and the type, and a non-null value whose runtime class is neither a supported bare
     * number ({@code Byte}/{@code Short}/{@code Integer}/{@code Long}, written by the
     * nested dump through {@code writeNumber()}) nor a structure with {@code @FieldOrder}
     * fields is rejected too — previously both cases fell through to a cloned builder
     * that found no ordered fields and silently wrote zero bytes, losing the value and
     * desynchronizing every field after it.
     */
    private boolean writeClassInstance(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Class fieldType = f.getType();
        if (isUnsupportedSimpleType(fieldType)) {
            throw new FieldWriteException("Can not write field " + f.getName() + ", type: "
                    + fieldType.getName() + " of class " + instance.getClass().getName()
                    + ": the type has no stream representation; supported field types are"
                    + " byte/short/int/long (primitive or boxed), String, List/Map/array"
                    + " containers and nested structures with @FieldOrder fields");
        }
        Method m = getterOf(f);
        Object obj = m.invoke(instance);
        if (obj == null) {
            // issue 12: a null nested structure is rejected before the prefix, the value
            // and the postfix, not silently written as zero bytes
            throw nullValue("field " + fieldPath(f));
        }
        if (!isWritableNestedValue(obj)) {
            throw new FieldWriteException("Can not write field " + f.getName() + ", type: "
                    + obj.getClass().getName() + " of class " + instance.getClass().getName()
                    + ": the value is neither a supported bare number (Byte/Short/Integer/Long)"
                    + " nor a structure with @FieldOrder fields, so writing it would silently"
                    + " produce zero bytes");
        }
        DumpBuilder builder = childBuilder(fieldPath(f));
        writePrefix(f);
        builder.dump(obj);
        writePostfix(f);
        return true;
    }

    /**
     * True for the scalar types that have no stream representation and must be rejected
     * loudly instead of being silently written as zero bytes (issue 07):
     * {@code boolean}/{@code char}/{@code float}/{@code double} and their boxes, and
     * enums (the loader can not instantiate them).
     */
    private static boolean isUnsupportedSimpleType(Class fieldType) {
        return fieldType.equals(boolean.class) || fieldType.equals(Boolean.class)
                || fieldType.equals(char.class) || fieldType.equals(Character.class)
                || fieldType.equals(float.class) || fieldType.equals(Float.class)
                || fieldType.equals(double.class) || fieldType.equals(Double.class)
                || fieldType.isEnum();
    }

    /**
     * True when a nested value can actually be written by a cloned builder: a supported
     * bare number (the nested {@code dump} writes it through {@code writeNumber()}) or a
     * structure declaring at least one {@code @FieldOrder} field. Anything else would
     * complete the nested dump without writing a single byte (issue 07).
     */
    private static boolean isWritableNestedValue(Object obj) {
        if (obj instanceof Byte || obj instanceof Short || obj instanceof Integer || obj instanceof Long) {
            return true;
        }
        return FieldsBuilder.buildFields(obj, new Object()).length > 0;
    }


    /**
     * The getter of the field on the runtime class of the instance, for every write that
     * reads the value of a field through the getter of that field: a number, a
     * {@code String}, an array, a list, a map, a nested structure, and the value of a
     * sized container, which {@link #checkContainerSize(Field)} reads before its writer
     * does. The getter comes from the cache of
     * {@link MemberCache#getter(Class, Field)}, resolved once per (runtime class, field)
     * pair; before the cache each of these fifteen sites looked it up again — and built
     * the name {@code getX} — for every value.
     *
     * <p>Not through here: the getter of a counter field, which
     * {@link #getSkipBytes(Field)} and
     * {@link #getExpectedContainerSize(Field, ContainerSize)} look up by its name, with
     * no {@code Field} in hand.
     *
     * <p>A missing getter must fail the dump exactly as the lookup of every single write
     * did before the cache: the {@code FieldWriteException} of {@link #dump(Object)}
     * gets the genuine {@code NoSuchMethodException} of the JDK as its cause, not an
     * exception built from the cached answer. The cache answers {@code null} only when
     * the reflective lookup throws, so on a cached miss the lookup runs once more and
     * its exception reaches the {@code catch} of the dump.
     *
     * <p><b>A field that does not belong to the instance is answered by the lookup by
     * name.</b> The cache rejects a {@link Field} whose declaring class is not an
     * ancestor of the runtime class of the instance before anything is touched — a rule
     * of lifetime of the cache, which keeps it. The fields of a dump are the ordered
     * fields of the very instance, so the pair can be rejected when {@code instance} is replaced before the last field
     * of a dump is written — in practice when {@link #dump(Object)} is re-entered on this
     * builder: a subclass may call it from its override of
     * {@link #writeListElement(Field, List, int)} for an element instead of letting
     * {@link #writeContainerElement} hand the element to a child builder. {@code dump}
     * then replaces {@code instance}, and the fields of the outer structure that remain
     * to be written are asked for the instance of the element. Such a pair gets what
     * every site answered before the cache — the lookup by name against the class of
     * the instance, uncached: it throws the {@code NoSuchMethodException} into the
     * {@code catch} of the dump, or it finds a getter of the same name of the other
     * class, whose value is then written. Nothing is stored for the pair and no counter
     * of the cache moves.
     *
     * <p>Only the lookup lives here. {@code invoke} stays at the sites that call this
     * method, in this class: {@code Method.invoke} checks access against its caller.
     *
     * @param f the field whose value is read
     * @return the getter of the field on the runtime class of the instance
     * @throws NoSuchMethodException the exception of the reflective lookup, when the
     *         runtime class has no getter for the field
     */
    private Method getterOf(Field f) throws NoSuchMethodException {
        Method getter;
        try {
            getter = MemberCache.getter(instance.getClass(), f);
        } catch (IllegalArgumentException e) {
            // the field does not belong to the runtime class of the instance (see the
            // comment above): the lookup by name, uncached, as before the cache — it
            // throws the NoSuchMethodException of the JDK into the catch of the dump
            return ReflectionHelper.getGetter(instance.getClass(), f);
        }
        if (getter == null) {
            // a cached miss: the lookup throws the NoSuchMethodException of the JDK
            getter = ReflectionHelper.getGetter(instance.getClass(), f);
        }
        return getter;
    }

    /**
     * The dotted path of {@code f} within the root object being dumped (issue 12): the
     * bare field name at the root, prefixed with the path of the enclosing field or
     * container element for a nested builder (e.g. {@code inner.values}).
     */
    private String fieldPath(Field f) {
        return fieldPathPrefix.isEmpty() ? f.getName() : fieldPathPrefix + "." + f.getName();
    }

    /**
     * The uniform issue-12 rejection of a null value: null has no stream representation
     * (the loader has no presence encoding), so it is rejected before any of its bytes —
     * prefix, value or postfix — are written, instead of silently writing zero bytes and
     * desynchronizing the loader.
     */
    private FieldWriteException nullValue(String path) {
        return new FieldWriteException("Can not write null value for " + path + " of class "
                + instance.getClass().getName() + ": null has no stream representation"
                + " (the loader has no presence encoding), so it is rejected before any of"
                + " its bytes are written instead of silently writing zero bytes and"
                + " desynchronizing the loader (the issue-12 null contract)");
    }

    /**
     * A builder over the same stream for a nested value, carrying the full path of the
     * field or container element being written so that a null rejection inside the nested
     * structure names the full field path (issue 12). The child is created with
     * {@link #clone()}, so it keeps the runtime type of this builder: a subclass with an
     * overridden {@code dump()} stays in charge of the whole dump tree instead of being
     * silently replaced by a plain {@code OutputStreamBuilder} for nested values
     * (issue 23).
     */
    private OutputStreamBuilder childBuilder(String pathPrefix) throws FieldWriteException {
        OutputStreamBuilder child;
        try {
            child = (OutputStreamBuilder) this.clone();
        } catch (CloneNotSupportedException e) {
            throw new FieldWriteException("Can not call clone() method");
        }
        child.fieldPathPrefix = pathPrefix;
        return child;
    }

    /**
     * Clones this builder for writing one nested value (see {@link #childBuilder}). The
     * clone is created with {@code super.clone()}, so it keeps the runtime type of this
     * builder: a subclass with an overridden {@code dump()} stays in charge of the whole
     * dump tree instead of being silently replaced by a plain {@code OutputStreamBuilder}
     * for nested values (issue 23 — the dump analogue of the loader issue 11).
     *
     * <p>The copy is shallow: {@code out} is shared deliberately — every builder of one
     * dump tree writes to the same stream and must see one stream position — and any
     * fields a subclass adds are shared with the clone by reference. A subclass with
     * mutable per-dump state that must NOT be shared between the root and the nested
     * builders has to override {@code clone()} and copy or reset that state itself;
     * {@code instance} needs no handling because {@code dump()} overwrites it first thing
     * on every call.
     */
    @Override
    protected Object clone() throws CloneNotSupportedException {
        return super.clone();
    }
}
