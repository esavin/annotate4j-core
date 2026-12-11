package annotate4j.core.bin.loader;

import annotate4j.core.Loader;
import annotate4j.core.annotation.FieldPostfix;
import annotate4j.core.annotation.FieldPrefix;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.exceptions.*;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ClassSwitcher;
import annotate4j.core.bin.utils.ClassSwitcherImpl;
import annotate4j.core.bin.utils.ContainerSizeHelper;
import annotate4j.core.bin.utils.GenericTypeResolver;
import annotate4j.core.bin.utils.MemberCache;
import annotate4j.core.bin.utils.ReflectionHelper;

import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author Eugene Savin
 */
public abstract class GenericLoader implements Loader, Cloneable {

    protected DataInput in;
    protected Object instance = null;
    Object parent = null;
    /**
     * The byte-counting wrapper around the input stream, shared by the whole loader clone
     * tree (issue 14); null when the loader was created over a raw {@code DataInput} — then
     * the truncated-element detection falls back to the partial-instance marker.
     */
    CountingInputStream countingStream;
    /**
     * Bytes consumed by the read operations of this loader tree, shared by every clone of
     * the tree (issue 01). It backs the zero-progress detection of until-EOF containers
     * when the loader was created over a raw {@code DataInput}: {@code streamPosition()}
     * returns -1 there, and two unknown (-1) positions must not be mistaken for a zero-byte
     * element, so progress is measured by this counter instead. One array element is used
     * so that {@code super.clone()} shares the counter across the whole load tree.
     */
    protected final long[] readByteCount = {0};
    /**
     * Default value of {@link #maxNestingDepth} (issue 02). 256 nested-structure levels is
     * far beyond what real binary formats use, yet shallow enough to fail with a managed
     * {@code FieldReadException} long before the JVM stack is exhausted.
     */
    public static final int DEFAULT_MAX_NESTING_DEPTH = 256;
    /**
     * Default value of {@link #maxFixedStringBytes} (issue 15): {@link Integer#MAX_VALUE}
     * keeps every size readable that was readable before the limit existed — the guard
     * against sizes that can not be allocated at all ({@code < 0} or
     * {@code > Integer.MAX_VALUE}) is unconditional and does not depend on this setting.
     * For untrusted input configure a lower limit with {@link #setMaxFixedStringBytes(int)}
     * so that even a size near {@code Integer.MAX_VALUE} is rejected before the buffer
     * allocation instead of exhausting the heap.
     */
    public static final int DEFAULT_MAX_FIXED_STRING_BYTES = Integer.MAX_VALUE;
    /**
     * The configured maximum size in bytes of a fixed-size {@code String} field
     * ({@code @ContainerSize}) of this load (issue 15); see
     * {@link #setMaxFixedStringBytes(int)}. Clones copy the value at clone time, and clones
     * are only created during the load, so a limit set on the root loader before the load
     * applies to the whole load tree.
     */
    protected int maxFixedStringBytes = DEFAULT_MAX_FIXED_STRING_BYTES;
    /**
     * Default value of {@link #maxContainerElements}: no limit. A list or a map grows
     * element by element, each one paid for with bytes of the stream, so a hostile count
     * can not exhaust the heap there, and every previously readable size stays readable.
     * The guard that IS unconditional is the allocation check for the containers allocated
     * in full before the first element is read (every sized array and the buffer of a
     * fixed-size {@code String}): a length the JVM refuses or an allocation that can not fit
     * into the maximum heap could never succeed, so it fails with a managed
     * {@code FieldReadException} instead of an {@code OutOfMemoryError}. For untrusted input configure a lower element limit with
     * {@link #setMaxContainerElements(long)} on top of it.
     */
    public static final long DEFAULT_MAX_CONTAINER_ELEMENTS = Long.MAX_VALUE;
    /**
     * The configured maximum number of elements of a sized container field
     * ({@code @ContainerSize}) of this load; see {@link #setMaxContainerElements(long)}.
     * Clones copy the value at clone time, and clones are only created during the load, so
     * a limit set on the root loader before the load applies to the whole load tree.
     */
    protected long maxContainerElements = DEFAULT_MAX_CONTAINER_ELEMENTS;
    /**
     * The memory estimate of one element of an object array ({@code Item[]},
     * {@code String[]}, {@code Integer[]}, ...): one reference. Every element the loader
     * stores is a non-null object larger than a reference, so the estimate never
     * understates the real demand.
     */
    private static final int REFERENCE_BYTES = 8;
    /**
     * The largest array length the HotSpot family of JVMs allocates: a request of
     * {@code Integer.MAX_VALUE - 1} or {@code Integer.MAX_VALUE} elements fails there with
     * "Requested array size exceeds VM limit" whatever the heap size, so such a count is
     * rejected before the allocation is attempted, exactly like an allocation that does not
     * fit the heap.
     */
    private static final long MAX_ALLOCATABLE_LENGTH = Integer.MAX_VALUE - 2L;
    /**
     * The configured nesting-depth limit of this load (issue 02); see
     * {@link #setMaxNestingDepth(int)}. Clones copy the value at clone time, and clones
     * are only created during the load, so a limit set on the root loader before the load
     * applies to the whole load tree.
     */
    protected int maxNestingDepth = DEFAULT_MAX_NESTING_DEPTH;
    /**
     * Current nesting depth of the load tree (issue 02), shared by every clone of the
     * tree — one array element, so {@code super.clone()} shares the counter. Incremented
     * before every nested-structure read (a nested field or a container element of a
     * structure type) and decremented when the nested load returns; guarded by
     * {@link #enterNestedStructure(Class)} so a structure that recurses without a base
     * case fails with a managed {@code FieldReadException} instead of a
     * {@code StackOverflowError}.
     */
    protected final int[] nestingDepth = {0};
    Map<String, Object> injectedVariable;
    boolean isNeedInjection = false;
    ClassSwitcher cs = new ClassSwitcherImpl();
    /**
     * Key of the warned-injection set (plan task 5.2): the missing-setter injection WARNING
     * of issue 13 is logged once per (field name, target class) pair per load tree instead
     * of once per injected instance — the class, not the instance, decides whether a setter
     * exists, so the repetitions carried no information.
     */
    record InjectionWarningKey(String fieldName, Class<?> targetClass) {}
    /**
     * The (field name, target class) pairs whose missing-setter injection WARNING was
     * already logged during this load (plan task 5.2): one load broadcasts the injected
     * values to every nested instance, and every instance of a class without a matching
     * setter produced the same WARNING line — about 1.7 million identical lines per load of
     * a {@code jrt:/java.base} sweep, which also measurably slowed the load. Shared by every
     * clone of the tree — {@code super.clone()} shares the set, like
     * {@code countingStream} — so the FIRST occurrence of a pair still warns (a typo in
     * {@code @Inject.fieldName} must not stay silent, issue 13) and only the repetitions
     * for further instances of the same class are skipped.
     */
    final Set<InjectionWarningKey> warnedInjections = new HashSet<>();
    protected final Map<Field, SkipBytes> skipBytesForField = new HashMap<>();

    boolean readClassInstance(Field f) throws FieldReadException {
        // issue 30: the dumper wraps a nested object into the @FieldPrefix/@FieldPostfix
        // literals (OutputStreamBuilder.writeClassInstance) — consume and verify them so
        // the value bytes are read at the right position and the stream stays synchronized
        verifyPrefix(f);
        Object o = readClassInstance(f.getType());
        verifyPostfix(f);
        Method m;
        try {
            m = setterOf(f);
            m.invoke(instance, o);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not call setter for " + instance.getClass().getName() +
                    " class, field " + f.getName(), e);
        }
        return true;
    }

    /**
     * The setter of the field on the runtime class of the instance, for the reads that can
     * not do without one: the value of a {@code String} field, of an array field, of a
     * nested structure field, and of a map the loader creates. The setter comes from the
     * cache of {@link MemberCache#setter(Class, Field)}, resolved once per (runtime
     * class, field) pair; before the cache the lookup ran on every read of an array field,
     * of a nested structure field and of a map the loader created, and once per load tree
     * for the value of a {@code String} field. The setter of a list the loader creates
     * does not come through here: {@code readList} looks it up by the type {@code List},
     * not by the type of the field, on every read that creates the list.
     *
     * <p>A missing setter must fail the read exactly as the reflective lookup did before
     * the cache: the {@code FieldReadException} of the read gets the genuine
     * {@code NoSuchMethodException} of the JDK as its cause, not an exception built from
     * the cached answer. The cache answers {@code null} only when the reflective lookup
     * throws, so on a cached miss the lookup runs once more and its exception reaches the
     * {@code catch} of the read.
     *
     * <p><b>A field that does not belong to the instance is answered by the lookup by
     * name.</b> The cache rejects a {@link Field} whose declaring class is not an
     * ancestor of the runtime class of the instance before anything is touched — a rule
     * of lifetime of the cache, which keeps it. On every path of the library the field
     * is one of the ordered fields of the instance the loader held when {@code load()}
     * began, and the instance does not change before {@code load()} returns: a nested
     * structure and the inheritor of a class switch are loaded by clones. The pair can be
     * rejected when {@code instance} is replaced in the middle of a structure — in
     * practice when {@code load} is re-entered on this loader: a subclass may load an element it created with
     * {@code load(element, null)} from its override of
     * {@code readContainerEntry(Class, Field)} instead of leaving it to
     * {@code readClassInstance(Class)} and a clone —, which replaces {@code instance}:
     * the fields of the outer structure that remain to be read are then asked for the
     * element. Such a pair gets what the reads answered before the cache — the lookup
     * by name against the class of the instance, uncached: it throws the
     * {@code NoSuchMethodException} into the {@code catch} of the read, or it finds a
     * setter of the same name of the other class, which is invoked on the instance.
     * {@code InputStreamLoader.readField} answers the same way. Nothing is stored for
     * the pair and no counter of the cache moves.
     *
     * @param f the field whose value was read
     * @return the setter of the field on the runtime class of the instance
     * @throws NoSuchMethodException the exception of the reflective lookup, when the
     *         runtime class has no setter for the field
     */
    private Method setterOf(Field f) throws NoSuchMethodException {
        Method setter;
        try {
            setter = MemberCache.setter(instance.getClass(), f);
        } catch (IllegalArgumentException e) {
            // the field does not belong to the runtime class of the instance (see the
            // comment above): the lookup by name, uncached, as before the cache — it
            // throws the NoSuchMethodException of the JDK into the catch of the read
            return ReflectionHelper.getSetter(instance.getClass(), f.getName(), f.getType());
        }
        if (setter == null) {
            // a cached miss: the lookup throws the NoSuchMethodException of the JDK
            setter = ReflectionHelper.getSetter(instance.getClass(), f.getName(), f.getType());
        }
        return setter;
    }

    boolean readContainer(Field f) throws IOException, FieldReadException {
        if (f.getType().equals(List.class)) {
            return readList(f);
        } else if (f.getType().isArray()) {
            return readArray(f);
        } else if (f.getType().equals(String.class)) {
            return readString(f);
        } else if (f.getType().equals(Map.class)) {
            return readMap(f);
        }
        return false;
    }

    private String readNullTerminatedString(byte terminator) throws FieldReadException {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int b;
            while ((b = in.readUnsignedByte()) != (terminator & 0xFF)) {
                readByteCount[0]++;
                buf.write(b);
            }
            readByteCount[0]++; // the terminator byte itself
            return buf.toString(StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw readFailure("Can not read bytes for null-terminated string", e);
        }
    }

    private boolean readString(Field f) throws
            FieldReadException, IOException {
        StringTerminator t = AnnotationHelper.getAnnotationOrNull(f, StringTerminator.class);
        // named containerSize, not cs: a local 'cs' would shadow the ClassSwitcher cs field
        ContainerSize containerSize = AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class);

        // issue 30: the dumper wraps the string into the @FieldPrefix/@FieldPostfix
        // literals (prefix, string bytes, terminator, postfix) — consume and verify them
        verifyPrefix(f);
        String result;
        if (t != null) {
            result = readNullTerminatedString(t.value());
        } else if (containerSize != null) {
            if (containerSize.untilEof()) {
                throw new FieldReadException("@ContainerSize(untilEof = true) is not supported for String field "
                        + f.getName() + " in class " + instance.getClass().getName()
                        + ": a string value needs a terminator (StringTerminator) or a fixed size");
            }
            result = new String(readByteArray(checkedFixedStringLength(f, getContainerReadSpec(f).size())),
                    StandardCharsets.ISO_8859_1);
        } else {
            result = readNullTerminatedString((byte) 0); // default: null-terminated string
        }
        verifyPostfix(f);

        try {
            Method m = setterOf(f);
            m.invoke(instance, result);
            return true;
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not receive setter for " + instance.getClass().getName() +
                    " class, field " + f.getName(), e);
        }
    }

    private boolean readArray(Field f) throws
            FieldReadException, IOException {

        ContainerReadSpec spec = getContainerReadSpec(f);
        Class elementType = f.getType().getComponentType();
        Object obj;

        if (elementType.isPrimitive()
                && !elementType.equals(int.class) && !elementType.equals(byte.class)
                && !elementType.equals(short.class) && !elementType.equals(long.class)) {
            // issue 20: only byte/short/int/long primitive arrays have a stream
            // representation (the same support matrix as the dumper's
            // OutputStreamBuilder.writeArray) — reject boolean/char/float/double arrays
            // here, in both the sized and the until-EOF mode, instead of falling through
            // to the generic object-array branch, where the (Object[]) cast of a
            // primitive array threw an unchecked ClassCastException
            throw new FieldReadException("Can not read field " + f.getName() + ", type: "
                    + f.getType().getTypeName() + " of class " + instance.getClass().getName()
                    + ": arrays of " + elementType.getName() + " are not supported"
                    + " (only byte, short, int and long primitive arrays have a stream"
                    + " representation)");
        }

        if (spec.mode() == ContainerReadMode.UNTIL_EOF) {
            // @ContainerSize(untilEof = true): read elements until the end of the stream
            obj = readArrayUntilEof(f, elementType);
        } else {
            long containerSize = spec.size();
            if (containerSize > Integer.MAX_VALUE) {
                throw new FieldReadException("Can not allocate array for field " + f.getName() + " in class "
                        + instance.getClass().getName() + ": container size " + containerSize
                        + " exceeds " + Integer.MAX_VALUE);
            }
            // the sized array readers allocate the whole array before the first element is
            // read: reject a count that is not allowed or could never be allocated here
            checkDeclaredContainerSize(f, elementType, containerSize, true);

            if (elementType.equals(int.class)) {
                obj = readIntArray(containerSize, isBigEndian(f));
            } else if (elementType.equals(byte.class)) {
                // the > Integer.MAX_VALUE guard above makes the narrowing exact
                obj = readByteArray((int) containerSize);
            } else if (elementType.equals(short.class)) {
                obj = readShortArray(containerSize, isBigEndian(f));
            } else if (elementType.equals(long.class)) {
                obj = readLongArray(containerSize, isBigEndian(f));
            } else {
                Object[] objectArray = (Object[]) Array.newInstance(elementType, (int) containerSize);
                for (int i = 0; i < containerSize; i++) {
                    objectArray[i] = readContainerEntry(elementType, f);
                }
                obj = objectArray;
            }
        }
        try {
            Method m = setterOf(f);
            m.invoke(instance, obj);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not receive setter for " + instance.getClass().getName() +
                    " class, field " + f.getName(), e);
        }
        return true;
    }

    /**
     * Reads an until-EOF array (issue 14): elements are collected into a growable buffer
     * until the end of the stream and then converted to the array type, so until-EOF reading
     * works uniformly for arrays, lists and maps. An end of stream exactly between two
     * elements terminates the array; an end of stream in the middle of an element raises a
     * truncated-stream {@code FieldReadException}. Elements are read exactly like list
     * elements (issue 09): the {@code LittleEndian} annotation of the field applies to
     * numeric elements, the same endianness rule as for sized arrays, lists and maps.
     */
    private Object readArrayUntilEof(Field f, Class elementType) throws FieldReadException {
        List<Object> elements = new ArrayList<>();
        long l = 0;
        while (true) {
            long elementStart = streamPosition();
            long progressStart = progressMarker();
            Object o;
            try {
                o = readContainerEntry(elementType, f);
            } catch (FieldReadException fre) {
                if (isEndOfStream(fre)) {
                    if (isTruncatedElement(elementStart, fre)) {
                        throw truncatedStreamException(f, l, fre);
                    }
                    // end of stream exactly at an element boundary: normal termination
                    break;
                }
                throw fre;
            }
            if (progressMarker() == progressStart) {
                // a zero-width element never requests the stream, so the loop would never
                // see the end of stream: fail fast before the element is added (issue 01)
                throw zeroProgressException(f, l);
            }
            elements.add(o);
            l++;
        }
        Object array = Array.newInstance(elementType, elements.size());
        for (int i = 0; i < elements.size(); i++) {
            Array.set(array, i, elements.get(i));
        }
        return array;
    }

    /**
     * Converts the resolved {@code long} size of a fixed-size {@code String} field into the
     * one checked {@code int} length that drives BOTH the buffer allocation and the read
     * (issue 15). Before this guard the {@code long} size was narrowed to {@code int} only
     * for the allocation while the read loop kept the original {@code long}, so a size of
     * {@code 2^32} allocated a zero-length buffer and then wrote into it
     * ({@code ArrayIndexOutOfBoundsException}), and other out-of-range sizes produced
     * {@code NegativeArraySizeException} or an uncontrolled allocation. A size outside
     * {@code 0..Integer.MAX_VALUE}, or above the configured {@link #maxFixedStringBytes}
     * maximum, fails here with a {@code FieldReadException} — before anything is allocated.
     */
    private int checkedFixedStringLength(Field f, long size) throws FieldReadException {
        if (size < 0) {
            throw new FieldReadException("Negative size " + size + " for String field " + f.getName()
                    + " in class " + instance.getClass().getName());
        }
        if (size > Integer.MAX_VALUE) {
            throw new FieldReadException("Can not allocate buffer for String field " + f.getName()
                    + " in class " + instance.getClass().getName() + ": size " + size
                    + " exceeds " + Integer.MAX_VALUE);
        }
        if (size > maxFixedStringBytes) {
            throw new FieldReadException("Size " + size + " of String field " + f.getName()
                    + " in class " + instance.getClass().getName()
                    + " exceeds the configured maximum " + maxFixedStringBytes
                    + " (see setMaxFixedStringBytes)");
        }
        // the buffer is allocated in full before a byte is read: a length that can not fit
        // into the heap could never be allocated (see checkDeclaredContainerSize)
        checkAllocatable(f, "a String buffer of " + size + " byte(s)", size, 1);
        return (int) size;
    }

    /**
     * Reads exactly {@code length} bytes (issue 15): the checked {@code int} length is used
     * both for the buffer allocation and for the read, so no {@code long}-to-{@code int}
     * narrowing can desynchronize the two. {@code DataInput.readFully} guarantees the exact
     * count and raises an {@code EOFException} when the stream ends earlier — the caller
     * wraps it into a {@code FieldReadException} with the stream-EOF marker (issue 03).
     */
    private byte[] readByteArray(int length) throws IOException {
        byte[] bArray = new byte[length];
        in.readFully(bArray);
        readByteCount[0] += length;
        return bArray;
    }

    private long[] readLongArray(long containerSize, boolean bigEndian) throws IOException {
        long[] lArray = new long[(int) containerSize];
        for (int l = 0; l < containerSize; l++) {
            long i = in.readLong();
            readByteCount[0] += 8;
            if (!bigEndian) {
                i = Long.reverseBytes(i);
            }
            lArray[l] = i;
        }
        return lArray;
    }

    private short[] readShortArray(long containerSize, boolean bigEndian) throws IOException {
        short[] sArray = new short[(int) containerSize];
        for (int l = 0; l < containerSize; l++) {
            int i = in.readUnsignedShort();
            readByteCount[0] += 2;
            if (!bigEndian) {
                i = Short.reverseBytes((short) i);
            }
            sArray[l] = (short) i;
        }
        return sArray;
    }

    private int[] readIntArray(long containerSize, boolean bigEndian) throws IOException {
        int[] iArray = new int[(int) containerSize];
        for (int l = 0; l < containerSize; l++) {
            int i = in.readInt();
            readByteCount[0] += 4;
            if (!bigEndian) {
                i = Integer.reverseBytes(i);
            }
            iArray[l] = i;
        }
        return iArray;
    }

    private Object readClassInstance(Class clazz) throws FieldReadException {
        enterNestedStructure(clazz);
        try {
            return readNestedClassInstance(clazz);
        } finally {
            exitNestedStructure();
        }
    }

    /**
     * Creates the nested instance of {@code clazz} through its no-argument constructor,
     * injects the injected values into it and loads its fields with a clone of this
     * loader.
     *
     * <p>The constructor comes from the cache of
     * {@link MemberCache#noArgConstructor(Class)}: one value per class — at most one
     * computation per racing thread —, reused by every further nested instance; before
     * the cache the lookup ran for every nested instance of every load. The
     * instantiation itself stays here: {@code Constructor.newInstance} checks access
     * against its caller, and the caller has to be the loader — a package-private
     * constructor, or a constructor of a package-private class, is invocable from the
     * package of the loader and from there alone, and nothing is made accessible
     * (decision K6). A constructor that throws, an abstract class, a non-public class,
     * an inaccessible constructor: the same {@code InvocationTargetException},
     * {@code InstantiationException}, {@code IllegalAccessException} causes as before
     * the cache.
     *
     * <p>A missing constructor must fail the load exactly as the reflective lookup did
     * before the cache: the {@code FieldReadException} gets the genuine
     * {@code NoSuchMethodException} of the JDK as its cause, not an exception built from
     * the cached answer. The cache answers {@code null} only when the reflective lookup
     * throws, so on a cached miss the lookup runs once more — inside the same
     * {@code try} — and its exception reaches the {@code catch}.
     */
    private Object readNestedClassInstance(Class clazz) throws FieldReadException {
        Object obj;
        try {
            Constructor<?> constructor = MemberCache.noArgConstructor(clazz);
            if (constructor == null) {
                // a cached miss: the lookup throws the NoSuchMethodException of the JDK
                constructor = clazz.getDeclaredConstructor();
            }
            obj = constructor.newInstance();
            if (isNeedInjection) {
                try {
                    InputStreamLoader.injectVariable(obj, injectedVariable, warnedInjections);
                } catch (ResolveException e) {
                    throw new FieldReadException("Can not inject variables into " + clazz.getName(), e);
                }
            }
        } catch (ReflectiveOperationException e) {
            // NoSuchMethodException: no no-arg constructor; InstantiationException: abstract
            // class or interface; IllegalAccessException: inaccessible constructor;
            // InvocationTargetException: the constructor itself threw
            throw new FieldReadException("Can not instantiate new instance of " + clazz.getName() + " class", e);
        }


        GenericLoader loader;
        try {
            loader = (GenericLoader) this.clone();
            loader.setInstance(obj);
        } catch (CloneNotSupportedException e) {
            throw new FieldReadException("Can not call clone() method");
        }

        return loader.load();
    }

    /**
     * Sets the maximum nesting depth of the load (issue 02): how many nested structures
     * (nested fields and structure-typed container elements) may be entered, one inside
     * another, before the load fails with a {@code FieldReadException}. The limit exists
     * because a recursive structure without a base case would otherwise recurse until a
     * {@code StackOverflowError} — an {@code Error}, not the declared checked exception.
     * Set it on the root loader before the load; the whole load tree of clones shares it.
     *
     * @param maxNestingDepth the limit, at least 1
     * @throws IllegalArgumentException if {@code maxNestingDepth} is less than 1
     */
    public void setMaxNestingDepth(int maxNestingDepth) {
        if (maxNestingDepth < 1) {
            throw new IllegalArgumentException("maxNestingDepth must be at least 1, got " + maxNestingDepth);
        }
        this.maxNestingDepth = maxNestingDepth;
    }

    /**
     * Sets the maximum size in bytes of a fixed-size {@code String} field
     * ({@code @ContainerSize}) of the load (issue 15). The limit exists for untrusted
     * input: without it a declared size up to {@link Integer#MAX_VALUE} passes the
     * allocation guard and can exhaust the heap before the stream is ever read. A declared
     * size above the limit fails the load with a {@code FieldReadException} before any
     * buffer is allocated. Set it on the root loader before the load; the whole load tree
     * of clones shares it. The default is {@link #DEFAULT_MAX_FIXED_STRING_BYTES}
     * ({@link Integer#MAX_VALUE}), which keeps every previously readable size readable.
     *
     * @param maxFixedStringBytes the limit in bytes, not negative
     * @throws IllegalArgumentException if {@code maxFixedStringBytes} is negative
     */
    public void setMaxFixedStringBytes(int maxFixedStringBytes) {
        if (maxFixedStringBytes < 0) {
            throw new IllegalArgumentException("maxFixedStringBytes must not be negative, got "
                    + maxFixedStringBytes);
        }
        this.maxFixedStringBytes = maxFixedStringBytes;
    }

    /**
     * Sets the maximum number of elements of a sized container field
     * ({@code @ContainerSize} with a fixed {@code value()} or a counter {@code fieldName()})
     * of this load: for arrays, lists and maps alike. The limit is an optional hard cap for
     * untrusted input - the size of a container field is taken from the stream - on top of
     * the unconditional heap sanity check (see {@link #DEFAULT_MAX_CONTAINER_ELEMENTS}). A
     * declared size above the limit fails the load with a {@code FieldReadException} before
     * anything is allocated or read. Set it on the root loader before the load; the whole
     * load tree of clones shares it. The default is
     * {@link #DEFAULT_MAX_CONTAINER_ELEMENTS} (no limit).
     *
     * @param maxContainerElements the limit in elements, not negative
     * @throws IllegalArgumentException if {@code maxContainerElements} is negative
     */
    public void setMaxContainerElements(long maxContainerElements) {
        if (maxContainerElements < 0) {
            throw new IllegalArgumentException("maxContainerElements must not be negative, got "
                    + maxContainerElements);
        }
        this.maxContainerElements = maxContainerElements;
    }

    /**
     * The memory bound of the allocation guards: the JVM maximum heap size. Protected so a
     * test can pin it to a fixed value and exercise the guards deterministically.
     */
    protected long maxHeapBytes() {
        return Runtime.getRuntime().maxMemory();
    }

    /**
     * Rejects the declared size of a sized container field before the container is
     * allocated or its read loop starts. Two independent guards:
     * <ul>
     * <li>the configured {@link #maxContainerElements} limit
     * ({@link #setMaxContainerElements(long)}) - for arrays, lists and maps alike, off by
     * default;</li>
     * <li>the unconditional allocation check for the containers that are allocated in full
     * before the first element is read (every sized array): a length the JVM refuses or an
     * allocation that can not fit into {@link #maxHeapBytes()} could never succeed, so the
     * load fails with a managed {@code FieldReadException} instead of an
     * {@code OutOfMemoryError}. A list or a map grows element by element, so only the limit
     * applies there.</li>
     * </ul>
     */
    private void checkDeclaredContainerSize(Field f, Class<?> elementType, long size,
                                            boolean allocatedInFull) throws FieldReadException {
        if (size > maxContainerElements) {
            throw new FieldReadException("Container size " + size + " of field " + f.getName()
                    + " in class " + instance.getClass().getName() + " exceeds the configured"
                    + " maximum " + maxContainerElements + " (see setMaxContainerElements)");
        }
        if (allocatedInFull) {
            checkAllocatable(f, "an array of " + size + " " + elementType.getTypeName() + " element(s)",
                    size, bytesPerElement(elementType));
        }
    }

    /**
     * The allocation guard proper. Two rules reject a request that could never succeed:
     * a length above {@link #MAX_ALLOCATABLE_LENGTH}, which the JVM refuses whatever the
     * heap, and {@code size} elements of {@code bytesPerElement} bytes each that do not fit
     * into {@link #maxHeapBytes()} — the comparison divides instead of multiplying, so
     * neither operand can overflow.
     */
    private void checkAllocatable(Field f, String what, long size, int bytesPerElement) throws FieldReadException {
        if (size > MAX_ALLOCATABLE_LENGTH) {
            throw new FieldReadException("Can not allocate " + what + " for field " + f.getName()
                    + " in class " + instance.getClass().getName() + ": the JVM does not allocate"
                    + " an array of " + size + " element(s) (its largest array length is "
                    + MAX_ALLOCATABLE_LENGTH + "), so the load fails before the allocation is"
                    + " attempted (see setMaxContainerElements)");
        }
        long maxHeap = maxHeapBytes();
        if (size > maxHeap / bytesPerElement) {
            throw new FieldReadException("Can not allocate " + what + " for field " + f.getName()
                    + " in class " + instance.getClass().getName() + ": it needs more memory"
                    + " than the JVM maximum heap of " + maxHeap + " byte(s), so the allocation"
                    + " could never succeed and the load fails before the heap is exhausted"
                    + " (see setMaxContainerElements)");
        }
    }

    /**
     * The memory estimate of one array element: the size of the primitive type for a
     * primitive array, {@link #REFERENCE_BYTES} for an object array. The primitive types
     * with no stream representation never reach here (readArray rejects them first).
     */
    private static int bytesPerElement(Class<?> elementType) {
        if (elementType.equals(byte.class)) {
            return 1;
        }
        if (elementType.equals(short.class)) {
            return 2;
        }
        if (elementType.equals(long.class)) {
            return 8;
        }
        if (elementType.equals(int.class)) {
            return 4;
        }
        return REFERENCE_BYTES;
    }

    /**
     * Enters one nesting level of the load tree (issue 02): the counterpart of
     * {@link #exitNestedStructure()}. Fails fast with a {@code FieldReadException} when
     * the configured {@link #maxNestingDepth} is already reached, so a structure that
     * recurses without a base case (or an input that nests deeper than the configured
     * limit) ends with a managed checked exception instead of a {@code StackOverflowError}.
     */
    protected void enterNestedStructure(Class clazz) throws FieldReadException {
        if (nestingDepth[0] >= maxNestingDepth) {
            throw new FieldReadException("Maximum nesting depth " + maxNestingDepth
                    + " exceeded while reading nested structure " + clazz.getName()
                    + ": either the structure recurses without a base case or the input"
                    + " nests deeper than the configured limit (see setMaxNestingDepth)");
        }
        nestingDepth[0]++;
    }

    /**
     * Leaves one nesting level entered with {@link #enterNestedStructure(Class)}.
     */
    protected void exitNestedStructure() {
        nestingDepth[0]--;
    }

    /**
     * How the number of elements of a container field is determined (issue 04): the read
     * mode is taken directly from the {@code @ContainerSize} annotation of the field and is
     * deliberately NOT encoded in the numeric size — a sized container whose size happens
     * to be {@link Long#MAX_VALUE} is still a sized container, and only {@code UNTIL_EOF}
     * enables the end-of-stream termination semantics of the container read loops.
     */
    protected enum ContainerReadMode {
        /**
         * The number of elements comes from {@code @ContainerSize(value = ...)} or from a
         * counter field ({@code @ContainerSize(fieldName = ...)}).
         */
        SIZED,
        /**
         * The container is read until the end of the stream
         * ({@code @ContainerSize(untilEof = true)}).
         */
        UNTIL_EOF
    }

    /**
     * The resolved read specification of a container field (issue 04): the read
     * {@link ContainerReadMode mode} plus the numeric size. The size is meaningful only
     * for {@link ContainerReadMode#SIZED}; for {@link ContainerReadMode#UNTIL_EOF} it is
     * {@code 0} and must not be consulted — the container read loops branch on the mode,
     * so a sized container with the size {@link Long#MAX_VALUE} never acquires until-EOF
     * semantics.
     */
    protected record ContainerReadSpec(ContainerReadMode mode, long size) {
    }

    /**
     * Resolves how the elements of a container field are read. Exactly one source must be
     * declared by the {@code @ContainerSize} annotation of the field (issue 14):
     * {@code value()} (a fixed size), {@code fieldName()} (a counter field, with the
     * unsigned reinterpretation of the width of the counter's type — {@code byte} as u1,
     * {@code short} as u2, see {@link ContainerSizeHelper#unsignedCounterValue(long, Number)}
     * — applied before {@code corrector()}), or
     * {@code untilEof() = true}, which yields the {@link ContainerReadMode#UNTIL_EOF}
     * mode — the container read loops then read until the end of the stream. The mode and
     * the size are kept separate (issue 04): the numeric size never selects the EOF
     * semantics, so a fixed or counter size of {@link Long#MAX_VALUE} stays a sized
     * container. A container field without the annotation is a configuration error and
     * fails fast with a {@code FieldReadException} (the validator rejects such structures
     * up front with {@code MissingContainerSizeException}). The declaration itself is
     * checked against the rules shared with the dumper and the validator (issue 16, see
     * {@link ContainerSizeHelper}): {@code value() == -1} means "no fixed size",
     * {@code value() >= 0} — including zero — is a valid fixed size, {@code value() < -1}
     * is an error, the size sources are mutually exclusive and {@code corrector()} is only
     * allowed in the counter-based mode; a violation fails with a
     * {@code FieldReadException} before any allocation or container loop. The counter +
     * corrector addition is overflow-safe (issue 17): a sum that does not fit in a
     * {@code long} fails with a {@code FieldReadException} instead of wrapping around into
     * a small, negative or {@code Long.MAX_VALUE} size.
     */
    protected ContainerReadSpec getContainerReadSpec(Field f) throws
            FieldReadException {

        ContainerSize cs = AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class);
        if (cs == null) {
            throw new FieldReadException("Container field " + f.getName() + " in class "
                    + instance.getClass().getName() + " has no @ContainerSize annotation:"
                    + " declare the number of elements with @ContainerSize(value = ...) or"
                    + " @ContainerSize(fieldName = ...), or read the container until the end"
                    + " of the stream with @ContainerSize(untilEof = true)");
        }
        // the declaration rules are shared with the dumper and the validator (issue 16):
        // an invalid or contradictory declaration fails here, BEFORE any allocation or
        // container loop, instead of degenerating into an unchecked
        // NegativeArraySizeException, a silently empty container or a silently ignored
        // counter/corrector
        ContainerSizeHelper.DeclarationProblem problem = ContainerSizeHelper.checkDeclaration(cs);
        if (problem != ContainerSizeHelper.DeclarationProblem.NONE) {
            throw new FieldReadException(
                    ContainerSizeHelper.describeProblem(problem, cs, f.getName(), instance.getClass().getName()));
        }
        if (cs.untilEof()) {
            return new ContainerReadSpec(ContainerReadMode.UNTIL_EOF, 0);
        }

        if (cs.value() != -1) {
            // a fixed size, including zero: the declaration checks above guarantee
            // value() >= 0, so the size is safe to allocate and loop over
            return new ContainerReadSpec(ContainerReadMode.SIZED, cs.value());
        }

        long corrector = cs.corrector();
        String counterFieldName = cs.fieldName();

        Method getter;
        try {
            getter = ReflectionHelper.getGetter(instance.getClass(), counterFieldName);
        } catch (NoSuchMethodException e) {
            throw new WrongContainerSizeFieldException(f.getName(), counterFieldName);
        }

        Object o = null;
        try {
            o = getter.invoke(instance);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not invoke getter " + getter.getName() + ", for class " +
                    instance.getClass().getName(), e);
        }
        if (o == null) {
            // the counter field may have a numeric declared type yet still be null (it
            // was never read, e.g. it carries no @FieldOrder): fail with a managed
            // FieldReadException instead of an unchecked NullPointerException (issue 26)
            throw new FieldReadException("The @ContainerSize counter field " + counterFieldName
                    + " of field " + f.getName() + " in class " + instance.getClass().getName()
                    + " is null: the counter must be a non-null java.lang.Number");
        }
        if (o instanceof Number) {
            Number n = (Number) o;
            // a negative counter is the sign-extended form of an unsigned value of the
            // width of its type: a byte counter is read as u1 (-56 -> 200), a short counter
            // as u2 (-25536 -> 40000) before the corrector is applied; a counter of any
            // other numeric type stays as is, so a negative one fails below
            long raw = ContainerSizeHelper.unsignedCounterValue(n.longValue(), n);
            long size;
            try {
                // overflow-safe addition (issue 17): a plain raw + corrector wraps around,
                // so a mathematically negative or too-large size could become a small
                // valid one (Long.MIN_VALUE + Long.MIN_VALUE == 0) or a spurious
                // Long.MAX_VALUE (Long.MIN_VALUE - 1)
                size = Math.addExact(raw, corrector);
            } catch (ArithmeticException e) {
                throw new FieldReadException("Container size overflow for field " + f.getName()
                        + " in class " + instance.getClass().getName() + ": counter " + raw
                        + " + corrector " + corrector + " does not fit in a long", e);
            }
            if (size < 0) {
                throw new FieldReadException("Negative container size " + size
                        + " for field " + f.getName() + " in class " + instance.getClass().getName());
            }
            return new ContainerReadSpec(ContainerReadMode.SIZED, size);
        }
        throw new WrongContainerSizeFieldTypeException(f.getName(), o.getClass().getName(), counterFieldName);
    }

    /**
     * The resolved numeric size of a sized container field.
     *
     * <p>Kept only as a source-compatibility bridge for loader subclasses written against
     * the earlier API — {@code annotate4j-classfile}'s {@code EntrySizeSupportLoader}, the
     * one subclass of this loader outside the project, overrides {@code readList} and calls
     * this method, so removing it (issue 04) silently broke that project against the
     * current source. Since issue 04 the numeric size alone does not describe a container:
     * use {@link #getContainerReadSpec(Field)} in new code.
     *
     * @param f the container field carrying {@code @ContainerSize}
     * @return the number of elements of a sized container; {@link Long#MAX_VALUE} for an
     *         until-EOF container, the sentinel the earlier API used for it
     * @throws FieldReadException when the declaration is invalid or the counter can not be
     *         resolved (the same failures as {@link #getContainerReadSpec(Field)})
     * @deprecated the size alone is ambiguous — a sized container with the size
     *             {@link Long#MAX_VALUE} is not an until-EOF one; use
     *             {@link #getContainerReadSpec(Field)}, which separates the mode from the
     *             size
     */
    @Deprecated
    protected long getContainerSize(Field f) throws FieldReadException {
        ContainerReadSpec spec = getContainerReadSpec(f);
        return spec.mode() == ContainerReadMode.UNTIL_EOF ? Long.MAX_VALUE : spec.size();
    }

    /**
     * Position of the shared stream in bytes, or -1 when the loader was created over a raw
     * {@code DataInput} without byte counting (see {@code InputStreamLoader}). All loaders
     * cloned from one root share the same counting stream, so the position is exact for
     * nested structures and container elements as well.
     */
    protected long streamPosition() {
        return countingStream == null ? -1 : countingStream.getCount();
    }

    /**
     * Monotonic progress marker of the until-EOF container loops (issue 01): the exact byte
     * position when the stream is counted, otherwise the byte count accumulated by the read
     * operations of the loader tree (see {@link #readByteCount}). Unlike
     * {@link #streamPosition()} it never returns -1, so an element read that left the marker
     * unchanged is guaranteed to have consumed no bytes — two unknown (-1) positions are
     * never mistaken for a zero-byte read.
     */
    protected long progressMarker() {
        return countingStream == null ? readByteCount[0] : countingStream.getCount();
    }

    /**
     * True when the failure was caused by a genuine end of the stream: the
     * {@link FieldReadException#isStreamEof() streamEof marker} set at an actual
     * {@code DataInput} read boundary (see {@link #readFailure(String, IOException)}). The
     * cause chain is deliberately NOT searched for an {@code EOFException} (issue 03):
     * application code — a constructor, a setter, an injection callback — may throw one, and
     * such a failure must fail the load, not terminate an until-EOF container as if the
     * stream ended.
     */
    protected boolean isEndOfStream(FieldReadException fre) {
        return fre.isStreamEof();
    }

    /**
     * Wraps an {@code IOException} caught at an actual {@code DataInput} read boundary into
     * a {@code FieldReadException}, marking it as a genuine end of stream when the cause is
     * an {@code EOFException} (issue 03). Only failures wrapped here — and propagated
     * unchanged through the load tree — are classified as the end of the stream by
     * {@link #isEndOfStream(FieldReadException)}; an {@code EOFException} anywhere else in a
     * cause chain belongs to application code and is never stream EOF.
     */
    protected static FieldReadException readFailure(String message, IOException e) {
        FieldReadException fre = new FieldReadException(message, e);
        fre.setStreamEof(e instanceof EOFException);
        return fre;
    }

    /**
     * Decides whether an end of stream hit while reading one container element means a
     * truncated stream ({@code true}) or the normal end of an until-EOF container
     * ({@code false} — the end of stream is exactly at the element boundary). With byte
     * counting the decision is exact: the element is truncated when it has already consumed
     * at least one byte. Without counting (a loader over a raw {@code DataInput}) the
     * partial-instance marker of the nested load is the best available evidence of a
     * partially read element.
     */
    protected boolean isTruncatedElement(long elementStart, FieldReadException fre) {
        if (elementStart >= 0) {
            return streamPosition() > elementStart;
        }
        return fre.getPartialCreatedInstance() != null;
    }

    /**
     * The failure raised when an until-EOF container ends in the middle of an element: the
     * stream is truncated and the container can not be completed (issue 14).
     */
    protected FieldReadException truncatedStreamException(Field f, long elementIndex, FieldReadException cause) {
        FieldReadException fre = new FieldReadException("Truncated stream: unexpected end of stream in the middle of element "
                + elementIndex + " of container field " + f.getName() + " in class "
                + instance.getClass().getName(), cause);
        // the stream genuinely ended (the cause is a stream-EOF failure): keep the marker so
        // that an outer until-EOF container classifies this element as truncated too (issue 03)
        fre.setStreamEof(true);
        return fre;
    }

    /**
     * The failure raised when an until-EOF container element was read successfully but
     * consumed no bytes (issue 01): such an element never requests the stream, so the loop
     * would never see the end of stream and would add elements until the heap is exhausted.
     * The load fails fast instead, before the element is added to the container.
     */
    protected FieldReadException zeroProgressException(Field f, long elementIndex) {
        return new FieldReadException("Element " + elementIndex + " of container field " + f.getName()
                + " in class " + instance.getClass().getName() + " consumed no bytes:"
                + " an until-EOF container can not make progress and would read elements forever");
    }

    protected int getSkipBytes(Field f) throws FieldReadException {

        if (!skipBytesForField.containsKey(f)) {
            try {

                skipBytesForField.put(f, AnnotationHelper.getAnnotation(instance.getClass(), f, SkipBytes.class));
            } catch (AnnotationNotSpecifiedException ee) {
                skipBytesForField.put(f, null);
                return 0;
            }
        }

        SkipBytes sb = skipBytesForField.get(f);
        if (sb == null) {
            return 0;
        }
        if (sb.value() != 0) {
            if (sb.value() < 0) {
                throw new FieldReadException("Negative @SkipBytes value " + sb.value()
                        + " on field " + f.getName() + " in class " + instance.getClass().getName()
                        + ": a skip count must not be negative");
            }
            return sb.value();
        }

        String counterFieldName = sb.fieldName();
        if (counterFieldName == null || counterFieldName.length() == 0) {
            return 0;
        }

        // a broken counter configuration is an error, not a silent zero skip (issue 10):
        // the dumper applies the same rules, so the two sides can not disagree on the
        // padding width
        Method getter;
        try {
            getter = ReflectionHelper.getGetter(instance.getClass(), counterFieldName);
        } catch (NoSuchMethodException e) {
            throw new FieldReadException("Can not find getter for the @SkipBytes counter field "
                    + counterFieldName + " of field " + f.getName() + " in class "
                    + instance.getClass().getName(), e);
        }

        Object o;

        try {
            o = getter.invoke(instance);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not invoke getter for field " + f.getName() + ", method "
                    + getter.getName(), e);
        }

        if (o instanceof Number) {
            Number n = (Number) o;
            int l = n.intValue();
            if (l < 0) {
                // the same unsigned reading as in getContainerReadSpec: a negative byte
                // counter is u1, a negative short counter is u2, a negative counter of any
                // other numeric type stays negative
                long unsigned = ContainerSizeHelper.unsignedCounterValue(l, n);
                if (unsigned < 0) {
                    throw new FieldReadException("Negative skip count " + l + " resolved from the"
                            + " @SkipBytes counter field " + counterFieldName + " of field " + f.getName()
                            + " in class " + instance.getClass().getName()
                            + ": a skip count must not be negative");
                }
                return (int) unsigned;
            }
            return l;
        }
        throw new FieldReadException("The @SkipBytes counter field " + counterFieldName
                + " of field " + f.getName() + " in class " + instance.getClass().getName()
                + " is " + (o == null ? "null" : "a " + o.getClass().getName())
                + ", not a java.lang.Number");
    }


    /**
     * Reads one numeric value of type {@code fieldType} ({@code long}/{@code int}/
     * {@code short}/{@code byte} and their wrappers, byte-reversed when
     * {@code bigEndian} is false). Returns {@code null} when {@code fieldType} is not a
     * numeric type — that is not an error: the caller falls through to container and
     * nested-structure reading.
     */
    Number readNumber(Class fieldType, boolean bigEndian) throws FieldReadException {
        try {
            if (fieldType.equals(long.class) || fieldType.equals(Long.class)) {
                long l = readLong();
                if (!bigEndian) {
                    l = Long.reverseBytes(l);
                }
                return l;
            }

            if (fieldType.equals(int.class) || fieldType.equals(Integer.class)) {
                int i = readInt();
                if (!bigEndian) {
                    i = Integer.reverseBytes(i);
                }
                return i;
            }

            if (fieldType.equals(short.class) || fieldType.equals(Short.class)) {
                short s = readShort();
                if (!bigEndian) {
                    s = Short.reverseBytes(s);
                }
                return s;
            }

            if (fieldType.equals(byte.class) || fieldType.equals(Byte.class)) {
                return readByte();
            }
        } catch (IOException e) {
            throw readFailure("Can not read field type " + fieldType.getName(), e);
        }
        return null;
    }

    protected boolean readMap(Field f) throws FieldReadException {

        // issue 18: the key and value types are resolved through the same shared generic
        // resolution rules as in the validators — a raw, nested, wildcard or
        // type-variable Map generic yields null and fails with a managed
        // FieldReadException instead of an unchecked ClassCastException
        Class<?> keyClass = GenericTypeResolver.resolveClassArgument(f, 0);
        Class<?> valueClass = GenericTypeResolver.resolveClassArgument(f, 1);
        if (keyClass == null || valueClass == null) {
            throw unsupportedContainerTypeException(f);
        }
        ContainerReadSpec spec = getContainerReadSpec(f);
        boolean untilEof = spec.mode() == ContainerReadMode.UNTIL_EOF;
        if (!untilEof) {
            checkDeclaredContainerSize(f, null, spec.size(), false);
        }
        Map map = null;
        boolean newMap = false;
        try {
            Method getter = ReflectionHelper.getGetter(instance.getClass(), f.getName());
            Object obj = getter.invoke(instance);
            if (obj instanceof Map) {
                map = (Map) obj;
            }
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not call getter for " + instance.getClass().getName() +
                    " class, field " + f.getName(), e);
        }
        Method setter = null;
        if (map == null) {
            map = new HashMap();
            newMap = true;
            // fail fast (issue 28): a container created by the loader can only be
            // installed through a setter, so a missing setter is reported before the
            // first pair is read, not after the stream is already consumed
            try {
                setter = setterOf(f);
            } catch (NoSuchMethodException e) {
                throw new FieldReadException("The getter of container field " + f.getName()
                        + " in class " + instance.getClass().getName() + " returned null and the"
                        + " field has no setter to install a new container: either pre-initialize"
                        + " the field with a mutable container or add a setter", e);
            }
        }
        long l = 0;
        while (untilEof || l < spec.size()) {
            // one element of a Map container is a key/value pair: the end-of-stream boundary
            // is checked before the key, so an EOF after a complete key (or in the middle of
            // one) is a truncated stream, not a normal termination (issue 14)
            long pairStart = streamPosition();
            long progressStart = progressMarker();
            Object key;
            Object value;
            try {
                // the field is passed so that @LittleEndian applies to numeric keys and
                // values (issue 09), the same endianness rule as for lists and arrays
                key = readContainerEntry(keyClass, f);
                value = readContainerEntry(valueClass, f);
            } catch (FieldReadException fre) {
                if (untilEof && isEndOfStream(fre)) {
                    if (isTruncatedElement(pairStart, fre)) {
                        throw truncatedStreamException(f, l, fre);
                    }
                    // end of stream exactly between two pairs: normal termination
                    break;
                }
                throw fre;
            }
            if (untilEof && progressMarker() == progressStart) {
                // a zero-width pair never requests the stream, so the loop would never see
                // the end of stream: fail fast before the pair is added (issue 01)
                throw zeroProgressException(f, l);
            }
            try {
                map.put(key, value);
            } catch (UnsupportedOperationException e) {
                // issue 28: an immutable container returned by the getter (Map.of(),
                // Collections.unmodifiableMap, ...) must not leak a raw
                // UnsupportedOperationException after a partial read
                throw new FieldReadException("Can not put pair " + l + " into the container of"
                        + " field " + f.getName() + " in class " + instance.getClass().getName()
                        + ": the " + map.getClass().getName() + " instance returned by the getter"
                        + " is immutable; a pre-initialized container must be mutable"
                        + " (e.g. new HashMap<>())", e);
            }
            l++;
        }


        if (newMap) {
            try {
                setter.invoke(instance, map);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new FieldReadException("Can not call setter for " + instance.getClass().getName() +
                        " class, field " + f.getName(), e);
            }
        }
        return true;

    }

    protected boolean readList(Field f) throws FieldReadException {
        // issue 18: the element type is resolved through the same shared generic
        // resolution rules as in the validators — a raw, nested, wildcard or
        // type-variable List generic yields null and fails with a managed
        // FieldReadException instead of an unchecked ClassCastException
        Class<?> clazz = GenericTypeResolver.resolveClassArgument(f, 0);
        if (clazz == null) {
            throw unsupportedContainerTypeException(f);
        }
        ContainerReadSpec spec = getContainerReadSpec(f);
        boolean untilEof = spec.mode() == ContainerReadMode.UNTIL_EOF;
        if (!untilEof) {
            checkDeclaredContainerSize(f, null, spec.size(), false);
        }
        List list = null;
        boolean newList = false;
        try {
            Method getter = ReflectionHelper.getGetter(instance.getClass(), f.getName());
            Object obj = getter.invoke(instance);
            if (obj instanceof List) {
                list = (List) obj;
            }
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new FieldReadException("Can not call getter for " + instance.getClass().getName() +
                    " class, field " + f.getName(), e);
        }
        Method setter = null;
        if (list == null) {
            list = new ArrayList();
            newList = true;
            // fail fast (issue 28): a container created by the loader can only be
            // installed through a setter, so a missing setter is reported before the
            // first element is read, not after the stream is already consumed
            try {
                setter = ReflectionHelper.getSetter(instance.getClass(), f.getName(), List.class);
            } catch (NoSuchMethodException e) {
                throw new FieldReadException("The getter of container field " + f.getName()
                        + " in class " + instance.getClass().getName() + " returned null and the"
                        + " field has no setter to install a new container: either pre-initialize"
                        + " the field with a mutable container or add a setter", e);
            }
        }
        long l = 0;
        while (untilEof || l < spec.size()) {
            long elementStart = streamPosition();
            long progressStart = progressMarker();
            Object o;
            try {
                o = readContainerEntry(clazz, f);
            } catch (FieldReadException fre) {
                if (untilEof && isEndOfStream(fre)) {
                    if (isTruncatedElement(elementStart, fre)) {
                        throw truncatedStreamException(f, l, fre);
                    }
                    // end of stream exactly between two elements: normal termination
                    break;
                }
                throw fre;
            }
            if (untilEof && progressMarker() == progressStart) {
                // a zero-width element never requests the stream, so the loop would never
                // see the end of stream: fail fast before the element is added (issue 01)
                throw zeroProgressException(f, l);
            }
            try {
                l += addListElement(f, list, o);
            } catch (UnsupportedOperationException e) {
                // issue 28: an immutable container returned by the getter (List.of(),
                // Collections.unmodifiableList, ...) must not leak a raw
                // UnsupportedOperationException after a partial read
                throw new FieldReadException("Can not add element " + l + " to the container of"
                        + " field " + f.getName() + " in class " + instance.getClass().getName()
                        + ": the " + list.getClass().getName() + " instance returned by the getter"
                        + " is immutable; a pre-initialized container must be mutable"
                        + " (e.g. new ArrayList<>())", e);
            }
        }


        if (newList) {
            try {
                setter.invoke(instance, list);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new FieldReadException("Can not call setter for " + instance.getClass().getName() +
                        " class, field " + f.getName(), e);
            }
        }
        return true;

    }

    /**
     * Builds the failure for a container field whose generic type can not be resolved to
     * direct class arguments by {@link GenericTypeResolver} (issue 18): raw containers,
     * nested generics, wildcards and type variables are not readable.
     */
    private FieldReadException unsupportedContainerTypeException(Field f) {
        return new FieldReadException("Unsupported container type "
                + f.getGenericType().getTypeName() + " of field " + f.getName() + " in class "
                + instance.getClass().getName() + ": only container types with direct class"
                + " type arguments (e.g. List<String>, Map<String, Integer>) are supported;"
                + " raw containers, nested generics, wildcards and type variables can not"
                + " be read");
    }

    /**
     * The single endianness rule of the loader (issue 09): a field is big-endian unless it
     * carries {@code @LittleEndian}. The rule is applied uniformly to scalar fields, to
     * primitive and boxed numeric arrays (sized and until-EOF alike), to numeric list
     * elements and to numeric map keys/values, so {@code load(dump(x))} reproduces
     * {@code x} for every supported combination. A {@code null} field (no annotation
     * context) is big-endian.
     */
    private static boolean isBigEndian(Field f) {
        return f == null || f.getDeclaredAnnotation(LittleEndian.class) == null;
    }

    /**
     * Stores one element that was read from a {@code List} container field and reports how
     * many positions of the container the element occupies on the stream. The default
     * stores the element as the single list entry it is and reports one position, so the
     * loop of {@link #readList(Field)} counts one position per element.
     *
     * <p>A format whose stream entries do not map one-to-one to list elements overrides
     * this method instead of {@code readList}: the Java constant pool, for example, stores a
     * {@code CONSTANT_Long_info} in two positions but keeps it as one object followed by a
     * {@code null} placeholder (annotate4j-classfile). The override stores the element
     * together with its placeholders and returns the number of positions consumed, so the
     * sized loop still stops at the declared size and the until-EOF loop reports positions.
     * The whole clone tree keeps the runtime class of the loader (see {@link #clone()}), so
     * the override applies to nested structures as well. A
     * {@code FieldReadException} raised here fails the load as it is; an
     * {@code UnsupportedOperationException} from an immutable container is reported by
     * {@code readList} (issue 28).
     *
     * @param f       the {@code List} field being read
     * @param list    the target list — the one returned by the getter, or the newly created one
     * @param element the element read by {@link #readContainerEntry(Class, Field)}
     * @return the number of container positions the element occupies, at least 1
     * @throws FieldReadException when the element can not be stored
     */
    protected long addListElement(Field f, List list, Object element) throws FieldReadException {
        list.add(element);
        return 1;
    }

    /**
     * Reads one container element (a list element, a map key or value, an array element).
     * Issue 30: the dumper wraps every such element into the ISO-8859-1 literals of
     * {@code @FieldPrefix}/{@code @FieldPostfix} of the container field
     * ({@code OutputStreamBuilder.writeContainerElement} / {@code writeStringArray}), so
     * the literals are consumed and verified here, around the element value. The one
     * exception is a PRIMITIVE element type: only an until-EOF primitive numeric array
     * ({@code byte[]}/{@code short[]}/{@code int[]}/{@code long[]}) reaches this method
     * with one, and the dumper writes primitive array elements raw, with no literals —
     * there {@code @FieldPrefix}/{@code @FieldPostfix} stay inert on both sides.
     */
    protected Object readContainerEntry(Class clazz, Field f) throws FieldReadException {
        boolean wrapped = !clazz.isPrimitive();
        if (wrapped) {
            verifyPrefix(f);
        }
        Object o;
        if (clazz.equals(int.class) || clazz.equals(Integer.class) ||
                clazz.equals(short.class) || clazz.equals(Short.class) ||
                clazz.equals(byte.class) || clazz.equals(Byte.class) ||
                clazz.equals(long.class) || clazz.equals(Long.class)) {
            o = readNumber(clazz, isBigEndian(f));

        } else if (clazz.equals(String.class)) {
            o = readNullTerminatedString((byte) 0);
        } else if (clazz.isArray()) {
            // issue 20: an array can never be a container entry — nested arrays have no
            // stream representation (the dumper rejects the same shape in
            // OutputStreamBuilder.writeContainerElement); reject loudly instead of
            // routing the array class to readClassInstance, which can not instantiate it
            throw new FieldReadException("Can not read array element of type "
                    + clazz.getTypeName() + " for field " + f.getName() + " in class "
                    + instance.getClass().getName() + ": nested arrays are not supported");
        } else {
            o = readClassInstance(clazz);
        }
        if (wrapped) {
            verifyPostfix(f);
        }
        return o;
    }

    /**
     * Consumes and verifies the {@link FieldPrefix} literal of {@code f}, if the field
     * carries the annotation (issue 30): the dumper writes the literal bytes before the
     * value, so the loader must read exactly the same bytes back — otherwise the prefix
     * would be read as value bytes and desynchronize every field after it. A literal that
     * does not match (corrupted or foreign stream) and a literal truncated by the end of
     * the stream fail with a {@code FieldReadException}; the truncated case carries the
     * stream-EOF marker (issue 03), so an until-EOF container classifies an end of stream
     * before the very first literal byte as its normal termination and one inside the
     * literal as a truncated element.
     */
    protected void verifyPrefix(Field f) throws FieldReadException {
        FieldPrefix prefix = AnnotationHelper.getAnnotationOrNull(f, FieldPrefix.class);
        if (prefix != null) {
            verifyLiteral("FieldPrefix", prefix.value(), f);
        }
    }

    /**
     * Consumes and verifies the {@link FieldPostfix} literal of {@code f}, if the field
     * carries the annotation (issue 30); the counterpart of {@link #verifyPrefix(Field)}
     * after the value bytes.
     */
    protected void verifyPostfix(Field f) throws FieldReadException {
        FieldPostfix postfix = AnnotationHelper.getAnnotationOrNull(f, FieldPostfix.class);
        if (postfix != null) {
            verifyLiteral("FieldPostfix", postfix.value(), f);
        }
    }

    /**
     * Reads exactly the ISO-8859-1 bytes of {@code literal} from the stream and compares
     * them byte for byte (issue 30). A mismatch raises a {@code FieldReadException} naming
     * the annotation, the field and the first differing byte — corrupted data is not an
     * end of stream, so no stream-EOF marker is set. An end of stream inside the literal
     * raises a stream-EOF-marked {@code FieldReadException} via
     * {@link #readFailure(String, IOException)}. The consumed bytes are counted into
     * {@code readByteCount} (issue 01) so literal bytes count as element progress in the
     * until-EOF container loops.
     */
    private void verifyLiteral(String kind, String literal, Field f) throws FieldReadException {
        byte[] expected = literal.getBytes(StandardCharsets.ISO_8859_1);
        if (expected.length == 0) {
            // an empty literal writes no bytes on dump and consumes none on load
            return;
        }
        byte[] actual = new byte[expected.length];
        try {
            in.readFully(actual);
        } catch (IOException e) {
            throw readFailure("Can not read the @" + kind + " literal \"" + literal + "\" of field "
                    + f.getName() + " in class " + instance.getClass().getName(), e);
        }
        readByteCount[0] += expected.length;
        for (int i = 0; i < expected.length; i++) {
            if (actual[i] != expected[i]) {
                throw new FieldReadException("@" + kind + " literal mismatch for field " + f.getName()
                        + " in class " + instance.getClass().getName() + ": expected the ISO-8859-1 bytes of \""
                        + literal + "\", but byte " + i + " of the stream is 0x"
                        + Integer.toHexString(actual[i] & 0xFF).toUpperCase() + " instead of 0x"
                        + Integer.toHexString(expected[i] & 0xFF).toUpperCase()
                        + ": the stream was not produced by the matching dumper or is corrupted");
            }
        }
    }

    private Long readLong() throws IOException {
        long v = in.readLong();
        readByteCount[0] += 8;
        return v;

    }

    private Integer readInt() throws IOException {
        int v = in.readInt();
        readByteCount[0] += 4;
        return v;

    }

    private Short readShort() throws IOException {
        short v = (short) in.readUnsignedShort();
        readByteCount[0] += 2;
        return v;

    }

    private Byte readByte() throws IOException {
        byte v = (byte) in.readUnsignedByte();
        readByteCount[0]++;
        return v;

    }

    public Object load(Object inheritor, Object superClass) throws FieldReadException {
        this.parent = superClass;
        setInstance(inheritor);
        return load();
    }

    /**
     * Clones this loader for reading one nested structure (see readClassInstance) or one
     * switched inheritor. The clone is created with super.clone(), so it keeps the runtime
     * type of this loader: a subclass with overridden read methods stays in charge of the
     * whole load tree instead of being silently replaced by another loader class (issue 11).
     *
     * <p>Shared deliberately between this loader and the clone (same references):
     * <ul>
     * <li>{@code in} — all loaders of one load tree read from the same stream and must see
     * one stream position;</li>
     * <li>{@code cs} — the same ClassSwitcher context applies to the whole tree;</li>
     * <li>{@code skipBytesForField} — the per-instance cache of issue 08 is shared across
     * the load tree: all clones belong to one single-threaded load, and sharing lets
     * nested structures and container elements reuse the annotation lookups resolved by
     * sibling loaders. The setters of the fields need no cache of the load tree any
     * longer: they come from {@link MemberCache}, keyed by the runtime class and the
     * field, for the life of the class (loader performance plan, task B.1);</li>
     * <li>{@code nestingDepth} / {@code readByteCount} — the nesting-depth guard of issue
     * 02 and the progress counter of issue 01 measure the whole load tree, so every clone
     * shares the same counter arrays;</li>
     * <li>{@code warnedInjections} — the warn-once state of the missing-setter injection
     * WARNING (plan task 5.2) spans the whole load tree, so every clone shares the same
     * set and a pair warns once per load, not once per injected instance.</li>
     * </ul>
     * {@code injectedVariable} is NOT shared (issue 13): the clone receives a copy
     * ({@code new HashMap<>(injectedVariable)}), so the child loader sees every value its
     * ancestors injected, but values the child adds while reading its own structure stay
     * inside the child's subtree — they do not leak back to the parent or sideways into
     * sibling subtrees, and parallel loads no longer race on one shared map.
     * {@code isNeedInjection} is copied explicitly. {@code parent} is reset to {@code null}
     * (no parent, issue 14 — the {@code new Object()} marker is gone) so the clone's field
     * walk covers the whole hierarchy of the new instance (the caller re-sets it via
     * load(inheritor, superClass) when a class switch must truncate the walk);
     * {@code instance} is overwritten by the caller right after cloning.
     */
    @Override
    protected Object clone() throws CloneNotSupportedException {
        GenericLoader loader = (GenericLoader) super.clone();
        loader.parent = null;
        loader.isNeedInjection = this.isNeedInjection;
        loader.injectedVariable = this.injectedVariable == null ? null : new HashMap<>(this.injectedVariable);
        return loader;
    }

    public void setClassSwitcher(ClassSwitcher cs) {
        this.cs = cs;
    }

    protected void setInstance(Object instance) {
        this.instance = instance;
    }

}
