package annotate4j.core.bin.loader;

import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.annotation.InjectContainer;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.utils.*;

import java.io.*;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * @author Eugene Savin
 */
public class InputStreamLoader extends GenericLoader {
    private static Logger log = Logger.getLogger(InputStreamLoader.class.getName());


    /**
     * Creates a loader that reads the annotated structure {@code instance} from {@code is}.
     *
     * <p>The loader does not close the stream: the caller owns {@code is} and is
     * responsible for closing it (e.g. with try-with-resources).
     *
     * @param is       the stream to read from; owned and closed by the caller
     * @param instance the annotated structure instance to fill
     * @throws NullPointerException if {@code is} or {@code instance} is {@code null}
     */
    public InputStreamLoader(InputStream is, Object instance) {
        // the counting wrapper lets the loader tell an end of stream exactly at an element
        // boundary from one in the middle of an element (truncated stream, issue 14)
        CountingInputStream countingIn = new CountingInputStream(
                Objects.requireNonNull(is, "input stream must not be null"));
        this.countingStream = countingIn;
        this.in = new DataInputStream(countingIn);
        this.instance = Objects.requireNonNull(instance, "structure instance must not be null");
    }

    InputStreamLoader(DataInput in, Map<String, Object> injectedVariable) {
        this.in = in;
        this.injectedVariable = injectedVariable;
    }


    private void readField(Field f) throws FieldReadException {
        Class fieldType = f.getType();
        // the setter comes from the cache of MemberCache, resolved once per (runtime
        // class, field) pair — the runtime class is part of the key (issue 11): sibling
        // subclasses may declare their own setters for a field inherited from a common
        // parent
        Method m = MemberCache.setter(instance.getClass(), f);
        if (m == null && log.isLoggable(Level.FINE)) {
            try {
                // the cache answers "no setter" only when this lookup throws, so it is run
                // again here — and only when the line below will be logged — for the
                // NoSuchMethodException of the JDK itself to be reported
                ReflectionHelper.getSetter(instance.getClass(), f.getName(), f.getType());
            } catch (NoSuchMethodException e) {
                // skip it: a missing setter is legal for a container that already holds
                // data — the loader fills the existing List/Map in place and never calls
                // a setter. Every field kind that does need a setter fails later, at the
                // point of use, with a FieldReadException; the lookup failure is logged
                // so it is not silent (issue 12).
                log.log(Level.FINE, "Can not find setter for field " + f.getName() + " in class "
                        + instance.getClass().getName(), e);
            }
        }

        try {
            int skipBytes = getSkipBytes(f);
            if (skipBytes > 0) {
                skipFully(skipBytes);
            }
            boolean b = false;
            try {
                boolean bigEndian = true;
                if (f.getDeclaredAnnotation(LittleEndian.class) != null){
                    bigEndian = false;
                }
                Number n = readNumber(fieldType, bigEndian);
                if (n != null) {
                    if (m != null) {
                        m.invoke(instance, n);
                        b = true;
                    } else {
                        throw new FieldReadException("Can not invoke setter for field " + f.getName() + ": method not found");
                    }
                }
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new FieldReadException("Can not invoke method " + m.getName(), e);
            }
            if (!b) {
                b = readContainer(f);
            }
            if (!b) {
                // neither a number nor a container: the field type is a nested annotated
                // structure — readClassInstance fills it or throws FieldReadException
                readClassInstance(f);
            }
        } catch (IOException e) {
            // an IOException caught here comes from an actual DataInput read (a sized array
            // or string read, skipBytes): mark a genuine end of stream so the until-EOF
            // container loops can classify it (issue 03)
            throw readFailure("Can not read " + fieldType.getName() + " from DataInput", e);
        }


    }


    /**
     * Skips EXACTLY {@code skipBytes} bytes of the stream (issue 10).
     * {@code DataInput.skipBytes()} may legally return less than requested — including
     * {@code 0} — even when data is still available (an {@code InputStream} is allowed to
     * answer {@code skip()} with {@code 0}), so a single call can not be trusted: the loop
     * skips until the exact count is consumed and falls back to reading and discarding one
     * byte when a skip makes no progress. An end of stream inside the padding raises an
     * {@code EOFException} — the caller wraps it into a {@code FieldReadException} with the
     * stream-EOF marker, so a truncated padding is always an error, even in front of an
     * until-EOF or zero-length container that would otherwise terminate "successfully" on
     * the untouched padding bytes. Every skipped or discarded byte is counted into
     * {@code readByteCount} (issue 01): only real progress may pass the zero-progress check
     * of the until-EOF container loops.
     */
    private void skipFully(int skipBytes) throws IOException {
        int remaining = skipBytes;
        while (remaining > 0) {
            int skipped = in.skipBytes(remaining);
            if (skipped > 0) {
                readByteCount[0] += skipped;
                remaining -= skipped;
                continue;
            }
            // skipBytes made no progress: a legal InputStream.skip() may return 0 even
            // when data is available — read and discard one byte instead (readByte
            // raises the EOFException when the stream is genuinely exhausted)
            in.readByte();
            readByteCount[0]++;
            remaining--;
        }
    }

    public Object load() throws FieldReadException {

        Field[] fields = FieldsBuilder.buildFields(instance, parent);

        // the injection flag is initialized ONCE from the inherited context (the
        // injectedVariable map copied by clone()) and stays true after the first value is
        // added below: resetting it per field lost the context before the nested fields of
        // a child structure, so deeper descendants were created without the values the
        // ancestors had injected (issue 22). The per-subtree scoping of the values
        // themselves is unchanged — clone() still hands every child a copy of the map.
        isNeedInjection = injectedVariable != null && !injectedVariable.isEmpty();

        for (int i = 0; i < fields.length; i++) {
            Field f = fields[i];

            List<Inject> injects = new ArrayList<>();

            Inject singleInject = AnnotationHelper.getAnnotationOrNull(f, Inject.class);
            InjectContainer injectContainer = AnnotationHelper.getAnnotationOrNull(f, InjectContainer.class);
            if (singleInject != null){
                injects.add(singleInject);
            }
            if (injectContainer != null){
                Inject[] injectArray = injectContainer.value();
                injects.addAll(Arrays.asList(injectArray));
            }
            for (Inject inject: injects ) {
                if (inject != null) {
                    try {
                        Object obj = null;
                        if (injectedVariable != null) {
                            obj = injectedVariable.get(inject.fieldName());
                        }
                        if (obj == null) {
                            Method m = ReflectionHelper.getGetter(instance.getClass(), inject.fieldName());
                            obj = m.invoke(instance);
                        }
                        if (obj == null) {
                            throw new FieldReadException("Can not receive field " + inject.fieldName() + " into class " + instance.getClass());
                        }
                        if (injectedVariable == null) {
                            injectedVariable = new HashMap<String, Object>();
                        }
                        injectedVariable.put(inject.fieldName(), obj);
                        isNeedInjection = true;
                    } catch (NoSuchMethodException e) {
                        throw new FieldReadException("Cannot find getter for field " + inject.fieldName() + " in class " + instance.getClass().getName());
                    } catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException e1) {
                        throw new FieldReadException("Can not invoke getter for field " + inject.fieldName() + " in class " + instance.getClass().getName());
                    }
                }
            }
            try {
                readField(f);
            } catch (FieldReadException fre){
                if (isEndOfStream(fre)){
                    // An end of stream while reading a top-level field leaves a partially
                    // created instance when the record was genuinely started: at least one
                    // field was already read (i > 0), or this load continues an inheritor
                    // selected by the ClassSwitcher (parent != null — the parent fields were
                    // read before the switch, so an EOF on the very first field of the
                    // inheritor is still a truncated record, not an empty one). Only an EOF
                    // before the very first field of a top-level structure leaves no partial
                    // instance: nothing was read. Container reads use this marker (or the
                    // exact byte position) to tell a truncated element from the normal end
                    // of an until-EOF container (issue 14).
                    if (i > 0 || parent != null) {
                        fre.setPartialCreatedInstance(instance);
                    }
                }
                throw fre;
            }
        }

        if (cs == null) {
            throw new FieldReadException("Can not switch structure: classSwitcher not defined (null)");
        }

        Object inheritor;
        try {
            inheritor = cs.switchClass(instance, injectedVariable);
        } catch (ResolveException e) {
            throw new FieldReadException(e);
        }

        if (inheritor != instance) {
            GenericLoader loader;
            try {
                if (injectedVariable != null) {
                    isNeedInjection = true;
                }
                loader = (GenericLoader) this.clone();
            } catch (CloneNotSupportedException e) {
                throw new FieldReadException("Can not call clone() method");
            }
            CastHelper castHelper = new CastHelperImpl();
            castHelper.cast(instance, inheritor);
            // a class switch recurses into load() without consuming input first: guard it
            // with the same nesting-depth limit (issue 02), so a pathological switcher
            // can not recurse until a StackOverflowError either
            enterNestedStructure(inheritor.getClass());
            try {
                inheritor = loader.load(inheritor, instance);
            } finally {
                exitNestedStructure();
            }
            return inheritor;
        }
        return instance;
    }

    /**
     * Injects every entry of {@code injectedVariable} into {@code injectable} through its
     * JavaBean setters. The setter for a key is resolved in two steps (issue 13): an exact
     * parameter-type match against the runtime class of the value first, then a scan of all
     * one-argument setters with that name whose parameter type the value is assignable to
     * (boxed for primitives) — so a {@code setX(List)} accepts an {@code ArrayList} or a
     * {@code LinkedList} value, and the most specific matching setter wins. A key with no
     * matching setter is skipped with a {@code WARNING} naming the field: a target class is
     * not required to accept every injected variable, but a typo in {@code @Inject.fieldName}
     * must not stay silent. During a load the WARNING is logged once per (field name,
     * target class) pair per loader tree (plan task 5.2 — the load path passes the shared
     * warn-once set to the package-private overload): the first occurrence still logs, the
     * repetitions for further instances of the same class added no information. A direct
     * call of this method has no load tree to share that state with, so it warns once per
     * pair per call.
     */
    public static void injectVariable(Object injectable, Map<String, Object> injectedVariable) throws ResolveException {
        injectVariable(injectable, injectedVariable, new HashSet<>());
    }

    /**
     * The load-path overload of {@link #injectVariable(Object, Map)}: {@code warnedInjections}
     * is the warn-once state shared by every clone of one loader tree (plan task 5.2), so
     * the missing-setter WARNING of a (field name, target class) pair is logged for the
     * first instance of the class only; the {@code null}-value WARNING is not deduplicated.
     */
    static void injectVariable(Object injectable, Map<String, Object> injectedVariable,
                               Set<GenericLoader.InjectionWarningKey> warnedInjections) throws ResolveException {
        Objects.requireNonNull(injectable, "injectable must not be null");
        if (injectedVariable == null || injectedVariable.isEmpty()) {
            // nothing to inject
            return;
        }
        Set<String> keys = injectedVariable.keySet();
        for (String key : keys) {
            Object obj = injectedVariable.get(key);
            if (obj == null) {
                // a null has no type to resolve a setter by: nothing can be injected for it.
                // The loader itself never puts a null into the map (the @Inject handling of
                // load() fails first), so this only guards the public method against
                // an unwrapped NullPointerException
                log.warning("Can not inject variable '" + key + "' into "
                        + injectable.getClass().getName() + ": the value is null");
                continue;
            }
            Method m = findInjectionSetter(injectable.getClass(), key, obj.getClass());
            if (m == null) {
                // the target class does not contain a setter for the variable that should be
                // injected; it is the responsibility of the target class to implement it —
                // the source of injection just declares that it is ready to provide the value,
                // but a missing setter (e.g. a typo in @Inject.fieldName) must be diagnosable.
                // Logged once per (key, target class) pair per load tree (plan task 5.2):
                // the class, not the instance, decides whether the setter exists, so the
                // repetitions for further instances of the same class add no information
                if (warnedInjections.add(new GenericLoader.InjectionWarningKey(key, injectable.getClass()))) {
                    log.warning("Can not inject variable '" + key + "' into "
                            + injectable.getClass().getName() + ": no suitable setter found");
                }
                continue;
            }
            try {
                m.invoke(injectable, obj);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new ResolveException("can not invoke setter " + m.getName() + " of class "
                        + injectable.getClass().getName(), e);
            }
        }
    }

    /**
     * Finds the setter of {@code clazz} named after {@code fieldName} that can accept a
     * value of type {@code valueClass}: the exact type first, then the most specific
     * one-argument setter whose parameter type the value is assignable to (primitive
     * parameters are compared by their boxed types). Returns {@code null} when no setter
     * matches.
     *
     * <p>When several assignable candidates remain and none of them is the most specific
     * (their parameter types are incomparable — e.g. {@code Serializable} and
     * {@code Comparable} both accept a {@code String}), the choice between them would
     * depend on the {@code Class.getMethods()} order, which is not a contract: the same
     * input could reach a different overload on another JDK. Such an ambiguity is
     * rejected with a {@code ResolveException} naming the field and listing the
     * candidate signatures (sorted, so the message itself is deterministic) instead of
     * invoking an arbitrary overload (issue 27).
     */
    private static Method findInjectionSetter(Class<?> clazz, String fieldName, Class<?> valueClass)
            throws ResolveException {
        String setterName = ReflectionHelper.getSetterName(fieldName);
        try {
            Method exact = clazz.getMethod(setterName, valueClass);
            // the seam of the tests of task B.2 of the loader performance plan: the
            // uncached lookup is counted where it completes
            MemberCache.countInjectionSetterLookup();
            return exact;
        } catch (NoSuchMethodException e) {
            // no exact match: scan the setters by name below
        }
        List<Method> candidates = new ArrayList<>();
        for (Method method : clazz.getMethods()) {
            if (!method.getName().equals(setterName) || method.getParameterCount() != 1) {
                continue;
            }
            if (wrap(method.getParameterTypes()[0]).isAssignableFrom(wrap(valueClass))) {
                candidates.add(method);
            }
        }
        if (candidates.isEmpty()) {
            // the seam of the tests of task B.2 of the loader performance plan: the
            // uncached lookup is counted where it completes
            MemberCache.countInjectionSetterLookup();
            return null;
        }
        // the most specific candidates: a candidate is dropped when another candidate's
        // parameter type is a strict subtype of its own; candidates with equal (boxed)
        // parameter types — e.g. a generic setter and its bridge method — count once
        List<Method> mostSpecific = new ArrayList<>();
        for (Method candidate : candidates) {
            Class<?> candidateType = wrap(candidate.getParameterTypes()[0]);
            boolean lessSpecific = false;
            boolean duplicate = false;
            for (Method other : candidates) {
                if (other == candidate) {
                    continue;
                }
                Class<?> otherType = wrap(other.getParameterTypes()[0]);
                if (candidateType.isAssignableFrom(otherType)) {
                    if (!candidateType.equals(otherType)) {
                        lessSpecific = true;
                        break;
                    }
                    // same boxed parameter type reported twice: keep the first only
                    if (candidates.indexOf(other) < candidates.indexOf(candidate)) {
                        duplicate = true;
                        break;
                    }
                }
            }
            if (!lessSpecific && !duplicate) {
                mostSpecific.add(candidate);
            }
        }
        if (mostSpecific.size() == 1) {
            // the seam of the tests of task B.2 of the loader performance plan: the
            // uncached lookup is counted where it completes
            MemberCache.countInjectionSetterLookup();
            return mostSpecific.get(0);
        }
        List<String> signatures = new ArrayList<>();
        for (Method method : mostSpecific) {
            signatures.add(method.toString());
        }
        Collections.sort(signatures);
        throw new ResolveException("Ambiguous injection of field '" + fieldName + "' into class "
                + clazz.getName() + ": value of type " + valueClass.getName() + " is assignable to "
                + "several setters and none of them is the most specific: " + signatures);
    }

    private static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        if (type == char.class) {
            return Character.class;
        }
        if (type == boolean.class) {
            return Boolean.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        return Void.class;
    }

}
