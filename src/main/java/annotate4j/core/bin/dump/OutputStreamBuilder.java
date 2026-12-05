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
import annotate4j.core.bin.utils.FieldsBuilder;
import annotate4j.core.bin.utils.ReflectionHelper;

import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;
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
 * terminator; the dumper does not pad or truncate it, so its byte length must match the
 * container size for the stream to stay in sync. String elements of lists, arrays and maps
 * are always written with the {@code 0} terminator because the loader reads them as
 * null-terminated.
 *
 * <p>Sized containers (issue 06): before the first byte of a {@code @ContainerSize}-sized
 * {@code List}/{@code Map}/array field is written — including its {@code SkipBytes} padding —
 * the actual element count ({@code size()}/array length, counting null elements) is compared
 * with the size the loader will read, computed with the same algorithm as
 * {@code GenericLoader.getContainerReadSpec} (fixed value, or counter field with the
 * unsigned-byte reinterpretation and the corrector). A mismatch fails the dump with a
 * {@link FieldWriteException} naming the field, the expected and the actual count, instead of
 * silently desynchronizing the stream. Until-EOF containers have no declared size and are
 * written as-is.
 *
 * <p>Null handling: null list elements are skipped silently (they can not be represented
 * in the stream); a map entry with a null key or value is skipped entirely, so the
 * remaining key/value pairs stay in sync. A null field value writes no value bytes; its
 * prefix/postfix are still written unless {@code skipIfFieldNull()} says otherwise.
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
 * and the annotation is a no-op there. The one known remaining asymmetry (documented, not a
 * bug): {@code FieldPrefix} / {@code FieldPostfix} bytes are written here but ignored by the
 * loader, so prefixed fields do not round-trip.
 *
 * @author Eugene Savin
 */
public class OutputStreamBuilder implements DumpBuilder, Cloneable {
    private DataOutput out;
    private Object instance;

    public OutputStreamBuilder(OutputStream out) {
        this.out = new DataOutputStream(out);
    }

    protected OutputStreamBuilder(DataOutput out){
        this.out = out;
    }

    public void dump(Object obj) throws FieldWriteException {
        this.instance = obj;
        if (instance == null) {
            return;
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
            IllegalAccessException, InvocationTargetException, IOException {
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
            IllegalAccessException, InvocationTargetException, IOException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Byte b = (Byte) m.invoke(instance);
        out.writeByte(b.intValue());


    }

    private void writeShort(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Short b = (Short) m.invoke(instance);
        if (!bigEndian) {
            b = Short.reverseBytes(b);
        }
        out.writeShort(b.intValue());
    }

    private void writeLong(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Long l = (Long) m.invoke(instance);
        if (!bigEndian) {
            l = Long.reverseBytes(l);
        }
        out.writeLong(l);
    }

    private void writeInt(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Integer i = (Integer) m.invoke(instance);
        if (!bigEndian) {
            i = Integer.reverseBytes(i);
        }
        out.writeInt(i.intValue());
    }

    private boolean writeString(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Class fieldType = f.getType();
        if (fieldType.equals(String.class)) {
            Method m = ReflectionHelper.getGetter(instance.getClass(), f);
            String s = (String) m.invoke(instance);
            writePrefix(f, s == null);
            if (s != null) {
                writeStringValue(f, s);
            }
            writePostfix(f, s == null);
            return true;
        }
        return false;
    }

    /**
     * Writes the ISO-8859-1 bytes of {@code s} followed by the terminator byte the loader
     * expects: the {@link StringTerminator} value when the field carries that annotation,
     * no terminator for a {@link ContainerSize} field (fixed size, written as-is), and the
     * default null terminator otherwise.
     */
    private void writeStringValue(Field f, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.ISO_8859_1));
        StringTerminator t = AnnotationHelper.getAnnotationOrNull(f, StringTerminator.class);
        if (t != null) {
            out.writeByte(t.value());
        } else if (AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class) == null) {
            out.writeByte(0);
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
     * wins, otherwise the counter field named by {@code fieldName()} supplies the count
     * (with the unsigned-byte reinterpretation of a negative value in the byte range). A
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
            if (l < 0 && l > -256) {
                // same unsigned-byte reinterpretation as in GenericLoader.getSkipBytes
                return l & 0xFF;
            }
            if (l < 0) {
                throw new FieldWriteException("Negative skip count " + l + " resolved from the"
                        + " @SkipBytes counter field " + counterFieldName + " of field " + f.getName()
                        + " in class " + instance.getClass().getName()
                        + ": a skip count must not be negative");
            }
            return l;
        }
        throw new FieldWriteException("The @SkipBytes counter field " + counterFieldName
                + " of field " + f.getName() + " in class " + instance.getClass().getName()
                + " is " + (o == null ? "null" : "a " + o.getClass().getName())
                + ", not a java.lang.Number");
    }

    private void writePrefix(Field f, boolean fieldIsNull) throws IOException {
        FieldPrefix prefix = AnnotationHelper.getAnnotationOrNull(f, FieldPrefix.class);
        if (prefix != null && !(fieldIsNull && prefix.skipIfFieldNull())) {
            out.write(prefix.value().getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    private void writePostfix(Field f, boolean fieldIsNull) throws IOException {
        FieldPostfix postfix = AnnotationHelper.getAnnotationOrNull(f, FieldPostfix.class);
        if (postfix != null && !(fieldIsNull && postfix.skipIfFieldNull())) {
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
     * writes no value bytes (the issue-12 null contract), so there is nothing to compare.
     * Null elements count toward the actual size — they must not implicitly reduce it.
     */
    private void checkContainerSize(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, FieldWriteException {
        Class fieldType = f.getType();
        if (!fieldType.equals(List.class) && !fieldType.equals(Map.class) && !fieldType.isArray()) {
            return;
        }
        ContainerSize cs = AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class);
        if (cs == null) {
            // no declared size to check against; a container without @ContainerSize is a
            // configuration error rejected by the validator (MissingContainerSizeException)
            return;
        }
        if (cs.untilEof()) {
            if (cs.value() != -1 || !cs.fieldName().isEmpty()) {
                // the same fail-fast combination check as GenericLoader.getContainerReadSpec
                throw new FieldWriteException("@ContainerSize(untilEof = true) on field " + f.getName()
                        + " in class " + instance.getClass().getName()
                        + " can not be combined with value() or fieldName()");
            }
            // until-EOF containers have no declared size: the whole container is written
            return;
        }
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Object container = m.invoke(instance);
        if (container == null) {
            // a null container writes no value bytes (the issue-12 null contract)
            return;
        }
        long expected = getExpectedContainerSize(f, cs);
        long actual = actualContainerSize(container);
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
     * {@code value()}, or the counter field named by {@code fieldName()} with the
     * unsigned-byte reinterpretation of a negative raw value in the byte range
     * ({@code raw & 0xFF}) applied before {@code corrector()}.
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
            long raw = n.longValue();
            if (raw < 0 && raw > -256) {
                // same unsigned-byte reinterpretation as in GenericLoader.getContainerReadSpec
                raw &= 0xFF;
            }
            long l = raw + cs.corrector();
            if (l < 0) {
                throw new FieldWriteException("Negative container size " + l
                        + " for field " + f.getName() + " in class " + instance.getClass().getName());
            }
            return l;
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
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        List l = (List) m.invoke(instance);
        if (l == null) return true;
        Iterator iter = l.iterator();
        while (iter.hasNext()) {
            writeContainerElement(f, iter.next());
        }
        return true;
    }

    private boolean writeMap(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Map map = (Map) m.invoke(instance);
        if (map == null) return true;
        Iterator iter = map.entrySet().iterator();
        while (iter.hasNext()) {
            Map.Entry entry = (Map.Entry) iter.next();
            Object key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null) {
                // null keys/values can not be represented in the stream (the loader has no
                // null concept for map entries); the whole entry is skipped so that the
                // remaining key/value pairs stay in sync
                continue;
            }
            writeContainerElement(f, key);
            writeContainerElement(f, value);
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
     * alike, mirroring {@code readContainerEntry}); any other element through a cloned
     * builder. Null elements are skipped silently - they can not be represented in the
     * stream (documented issue-10 behavior). An array element is rejected with
     * {@link FieldWriteException}: the loader reads container entries through
     * {@code readClassInstance}, which can not instantiate array classes, so writing
     * nothing would silently desynchronize the stream.
     */
    private void writeContainerElement(Field f, Object obj) throws IOException, FieldWriteException {
        if (obj == null) {
            return;
        }
        if (obj.getClass().isArray()) {
            // the loader reads container entries through readClassInstance, which can not
            // instantiate array classes - reject loudly instead of writing nothing
            throw new FieldWriteException("Can not write array element of type " + obj.getClass().getName()
                    + " for field " + f.getName() + " of class " + instance.getClass().getName()
                    + ": nested arrays are not supported");
        }
        writePrefix(f, false);
        if (obj instanceof String) {
            out.write(((String) obj).getBytes(StandardCharsets.ISO_8859_1));
            out.writeByte(0);
        } else if (obj instanceof Byte || obj instanceof Short || obj instanceof Integer || obj instanceof Long) {
            // numeric container elements are written with the byte order of the container
            // field (issue 09): previously they went through a cloned builder without the
            // field context and were always written big-endian, while the loader honored
            // @LittleEndian of the field
            writeContainerNumber((Number) obj, isBigEndian(f));
        } else {
            DumpBuilder builder;
            try {
                builder = (DumpBuilder) clone();
            } catch (CloneNotSupportedException e) {
                throw new FieldWriteException("Can not call clone() method");
            }
            builder.dump(obj);
        }
        writePostfix(f, false);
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
     * null array writes nothing (the same as a null list); null elements are skipped
     * silently, the documented container behavior.
     */
    private boolean writeObjectArray(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException, FieldWriteException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Object array = m.invoke(instance);
        if (array == null) {
            return true;
        }
        int length = Array.getLength(array);
        for (int i = 0; i < length; i++) {
            writeContainerElement(f, Array.get(array, i));
        }
        return true;
    }

    private boolean writeStringArray(Field f) throws NoSuchMethodException, InvocationTargetException, IllegalAccessException, IOException {
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        String[] array = (String[]) m.invoke(instance);
        for (int i = 0; i < array.length; i++) {
            String s = array[i];
            writePrefix(f, s == null);
            if (s != null) {
                // string array elements are read back as null-terminated strings
                out.write(s.getBytes(StandardCharsets.ISO_8859_1));
                out.writeByte(0);
            }
            writePostfix(f, s == null);
        }
        return true;
    }

    private boolean writeByteArray(Field f) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException {

        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        byte[] array = (byte[]) m.invoke(instance);
        for (int i = 0; i < array.length; i++) {
            byte b = array[i];
            out.writeByte(b);
        }
        return true;
    }

    private boolean writeShortArray(Field f, boolean bigEndian) throws NoSuchMethodException,
            IllegalAccessException, InvocationTargetException, IOException {

        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        short[] array = (short[]) m.invoke(instance);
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
            IllegalAccessException, InvocationTargetException, IOException {

        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        int[] array = (int[]) m.invoke(instance);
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
            IllegalAccessException, InvocationTargetException, IOException {

        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        long[] array = (long[]) m.invoke(instance);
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
        Method m = ReflectionHelper.getGetter(instance.getClass(), f);
        Object obj = m.invoke(instance);
        if (obj != null && !isWritableNestedValue(obj)) {
            throw new FieldWriteException("Can not write field " + f.getName() + ", type: "
                    + obj.getClass().getName() + " of class " + instance.getClass().getName()
                    + ": the value is neither a supported bare number (Byte/Short/Integer/Long)"
                    + " nor a structure with @FieldOrder fields, so writing it would silently"
                    + " produce zero bytes");
        }
        DumpBuilder builder;
        try {
            builder = (DumpBuilder) clone();
        } catch (CloneNotSupportedException e) {
            throw new FieldWriteException("Can not call clone() method");
        }
        writePrefix(f, obj == null);
        builder.dump(obj);
        writePostfix(f, obj == null);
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


    @Override
    protected Object clone() throws CloneNotSupportedException {
        return new OutputStreamBuilder(out);
    }
}
