package annotate4j.core.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.*;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * @author Eugene Savin
 */
public class SupportedTypeValidator implements Validator {
    private static Logger log = Logger.getLogger(SupportedTypeValidator.class.getName());

    private static final Set<Class> SUPPORTED_SIMPLE_TYPES = new HashSet<Class>();

    static {
        SUPPORTED_SIMPLE_TYPES.add(int.class);
        SUPPORTED_SIMPLE_TYPES.add(Integer.class);
        SUPPORTED_SIMPLE_TYPES.add(short.class);
        SUPPORTED_SIMPLE_TYPES.add(Short.class);
        SUPPORTED_SIMPLE_TYPES.add(long.class);
        SUPPORTED_SIMPLE_TYPES.add(Long.class);
        SUPPORTED_SIMPLE_TYPES.add(byte.class);
        SUPPORTED_SIMPLE_TYPES.add(Byte.class);
        SUPPORTED_SIMPLE_TYPES.add(String.class);
        SUPPORTED_SIMPLE_TYPES.add(int[].class);
        SUPPORTED_SIMPLE_TYPES.add(byte[].class);
        SUPPORTED_SIMPLE_TYPES.add(long[].class);
        SUPPORTED_SIMPLE_TYPES.add(short[].class);
    }

    /**
     * The only instance state is the configuration: whether to check that every nested
     * type the loader would instantiate — a nested structure field, a
     * {@code List}/{@code Map} entry, an array component — is a concrete class with an
     * accessible no-arg constructor (issue 21). Load validation requires the check
     * ({@link Validator#validateForLoad(Class)}); dump-only validation
     * ({@link Validator#validateForDump(Class)}) skips it, because the dumper writes
     * from an existing instance and never instantiates nested types.
     *
     * All mutable traversal state lives in a per-call {@link ValidationRun} (issue 24),
     * so a validator instance can be reused — sequentially or in parallel — and a
     * failed validation does not pollute the next call.
     */
    private final boolean checkNoArgConstructors;

    public SupportedTypeValidator() {
        this(true);
    }

    public SupportedTypeValidator(boolean checkNoArgConstructors) {
        this.checkNoArgConstructors = checkNoArgConstructors;
    }


    @Override
    public void validate(Class clazz) throws ValidationException {
        // the public top-level entry point: every call gets a fresh traversal state
        new ValidationRun().validate(clazz, false);
    }

    /**
     * Applies the issue-21 no-arg constructor check to a nested type, unless the check
     * is disabled (dump-only validation, see {@link Validator#validateForDump(Class)})
     * or the type is a supported simple type, which the loader reads from the stream
     * instead of instantiating.
     */
    private void checkNestedInstantiable(Class<?> nestedType) throws ValidationException {
        if (!checkNoArgConstructors || SUPPORTED_SIMPLE_TYPES.contains(nestedType)) {
            return;
        }
        checkNoArgConstructor(nestedType);
    }

    /**
     * Issue 21: the loader creates every nested object — a nested structure field, a
     * {@code List}/{@code Map} entry, an array component — through
     * {@code getDeclaredConstructor().newInstance()} ({@code GenericLoader.readNestedClassInstance},
     * {@code GenericLoader.readContainerEntry}), invoked from the loader's package
     * without {@code setAccessible}. A nested type must therefore be a concrete public
     * class with a public no-arg constructor. A missing no-arg constructor or an
     * abstract class is reported as {@code ValidationInstantiationException} (the loader
     * would fail with {@code NoSuchMethodException} or {@code InstantiationException});
     * a non-public constructor or class is reported as
     * {@code ValidationIllegalAccessException} (the loader would fail with
     * {@code IllegalAccessException}) — both naming the class, before any reading
     * starts. An interface keeps its pre-issue-21 rejection as
     * {@code UnsupportedTypeException} from the supported-type recursion. A constructor
     * that itself throws can not be detected statically and stays a load-time
     * {@code FieldReadException} with the {@code InvocationTargetException} cause.
     */
    private static void checkNoArgConstructor(Class<?> nestedType) throws ValidationException {
        if (nestedType.isPrimitive() || nestedType.isInterface()) {
            // primitives have no constructors (and report public|abstract|final
            // modifiers), and interfaces keep their pre-issue-21 UnsupportedTypeException
            // rejection from the supported-type recursion — neither reaches this check
            // in practice; guard anyway
            return;
        }
        if (Modifier.isAbstract(nestedType.getModifiers())) {
            throw new ValidationInstantiationException(nestedType,
                    new InstantiationException("abstract classes and interfaces can not be instantiated"));
        }
        Constructor<?> constructor;
        try {
            constructor = nestedType.getDeclaredConstructor();
        } catch (NoSuchMethodException e) {
            throw new ValidationInstantiationException(nestedType, e);
        }
        if (!Modifier.isPublic(constructor.getModifiers()) || !Modifier.isPublic(nestedType.getModifiers())) {
            throw new ValidationIllegalAccessException(nestedType, new IllegalAccessException(
                    "the no-arg constructor and its declaring class must be public"));
        }
    }

    /**
     * True for a concrete container implementation — {@code ArrayList}, {@code LinkedList},
     * {@code HashMap} or a user subtype of {@code List}/{@code Map} (issue 05). Only the
     * declared types {@code java.util.List} and {@code java.util.Map} themselves are
     * supported container types: they are the exact classes the loader and the dumper
     * dispatch on, so any concrete subtype would be silently handled as a nested structure
     * and its content read/written as zero bytes.
     */
    private static boolean isUnsupportedContainerSubtype(Class type) {
        return (List.class.isAssignableFrom(type) && !List.class.equals(type))
                || (Map.class.isAssignableFrom(type) && !Map.class.equals(type));
    }

    /**
     * The mutable traversal state of a single top-level {@link #validate(Class)} call
     * (issue 24). Before issue 24 this state lived in the validator instance, so
     * reusing an instance (or sharing it between threads) leaked results between
     * calls: a class was added to {@code supportedClasses} before the
     * {@code HasSubclass} switch checks completed, and after a failure the retry —
     * or a validation of a class nesting the failed one — passed without an
     * exception. Success memoization now happens only after the whole class —
     * fields, superclass chain and subclass switch — validated successfully, and
     * the recursion/in-progress state is separate from the success cache.
     */
    private class ValidationRun {

        private final Set<Class> processedClasses = new HashSet<Class>();
        private final Set<Class> supportedClasses = new HashSet<Class>(SUPPORTED_SIMPLE_TYPES);
        private final Set<Class> inProgressClasses = new HashSet<Class>();
        /**
         * The current validation path (issue 02): the classes being validated up the call
         * stack, in order, with the kind of edge each class was entered through.
         * {@code mandatoryEdgePath.get(i)} is {@code true} when {@code validationPath.get(i)}
         * was entered through a mandatory edge — a nested-structure field (read
         * unconditionally, no presence marker) or a superclass link (superclass fields are
         * always read). A container edge (a List/Map/array element type) is not mandatory:
         * an empty container terminates the recursion, so it is a base case.
         */
        private final List<Class> validationPath = new ArrayList<Class>();
        private final List<Boolean> mandatoryEdgePath = new ArrayList<Boolean>();

        private void validate(Class clazz, boolean mandatoryEdge) throws ValidationException {
            if (processedClasses.contains(clazz)) {
                return;
            }
            if (!inProgressClasses.add(clazz)) {
                // The class is already being validated up the call stack: a cycle in the type
                // graph. A cycle made only of mandatory edges has no base case — the loader
                // would recurse without ever terminating (issue 02) — so it is rejected. A
                // cycle that passes through a container edge is allowed: an empty container
                // terminates the recursion at load time.
                if (mandatoryEdge && isMandatoryCycle(clazz)) {
                    throw new MandatoryRecursionException(describeCycle(clazz));
                }
                return;
            }
            validationPath.add(clazz);
            mandatoryEdgePath.add(mandatoryEdge);
            try {
                doValidate(clazz);
                // Mark the class as processed only after a successful validation,
                // so that a failed validation is not "remembered" as a passed one.
                processedClasses.add(clazz);
            } finally {
                inProgressClasses.remove(clazz);
                validationPath.remove(validationPath.size() - 1);
                mandatoryEdgePath.remove(mandatoryEdgePath.size() - 1);
            }
        }

        /**
         * True when the cycle that would close by re-entering {@code clazz} consists only of
         * mandatory edges: every class on the current path above the previous occurrence of
         * {@code clazz} was itself entered through a mandatory edge (the closing edge is
         * mandatory by the caller's check). A single container edge on the cycle provides a
         * base case, so the cycle is not mandatory.
         */
        private boolean isMandatoryCycle(Class clazz) {
            int cycleStart = validationPath.lastIndexOf(clazz);
            for (int i = cycleStart + 1; i < mandatoryEdgePath.size(); i++) {
                if (!mandatoryEdgePath.get(i)) {
                    return false;
                }
            }
            return true;
        }

        private String describeCycle(Class clazz) {
            StringBuilder cycle = new StringBuilder();
            int cycleStart = validationPath.lastIndexOf(clazz);
            for (int i = cycleStart; i < validationPath.size(); i++) {
                cycle.append(validationPath.get(i).getName()).append(" -> ");
            }
            cycle.append(clazz.getName());
            return cycle.toString();
        }

        private void doValidate(Class clazz) throws ValidationException {
            boolean hasOrderedField = false;
            Field[] fields = clazz.getDeclaredFields();
            for (Field field : fields) {
                FieldOrder order = AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class);
                if (order != null) {
                    if (!hasOrderedField) {
                        hasOrderedField = true;
                    }
                    Class fieldType = field.getType();
                    if (supportedClasses.contains(fieldType)) {
                        continue;
                    }
                    if (isUnsupportedContainerSubtype(fieldType)) {
                        // issue 05: the loader and the dumper dispatch containers on the exact
                        // List/Map classes (GenericLoader.readContainer,
                        // OutputStreamBuilder.writeContainer), so a concrete container subtype
                        // would be treated as a nested structure and its content silently
                        // read/written as zero bytes — reject it up front
                        throw new UnsupportedTypeException(clazz.getName(), field.getName(), fieldType.getName());
                    }
                    // issue 19: the nested types of the field (array component, List element,
                    // Map key and value, or the declared type itself) are resolved by the
                    // shared type walker, so every validator traverses the same type graph;
                    // unresolvable container generics are rejected by the walker with
                    // UnsupportedTypeException (issue 18)
                    for (TypeGraphWalker.Node nested : TypeGraphWalker.nestedTypes(field)) {
                        Class<?> nestedType = nested.getType();
                        if (nestedType.isArray()) {
                            // issue 20: an array can never be a container entry — the loader
                            // reads container entries through readContainerEntry /
                            // readClassInstance, which can not instantiate array classes, and
                            // the dumper rejects the same shapes
                            // (OutputStreamBuilder.writeContainerElement). This covers an
                            // array whose component is itself an array (int[][], Item[][]) and
                            // a List/Map element, key or value type that is an array
                            // (List<int[]>, Map<String, int[]>); the primitive array classes
                            // in the supported-type set apply to whole fields only, never to
                            // container entries.
                            throw new UnsupportedTypeException(clazz.getName(), field.getName(),
                                    nestedType.getTypeName());
                        }
                        if (supportedClasses.contains(nestedType)) {
                            // already validated as a structure; a class may have been
                            // validated through a superclass link, which the loader never
                            // instantiates, so the issue-21 check still applies when the
                            // same class appears as a nested type
                            checkNestedInstantiable(nestedType);
                            continue;
                        }
                        // A container element (List/Map/array) is read only when the container
                        // is non-empty, so a container edge may terminate a recursion with an
                        // empty container; a direct nested-structure field is read
                        // unconditionally (issue 02).
                        boolean containerElement = nested.getEdgeKind() == TypeGraphWalker.EdgeKind.CONTAINER;
                        try {
                            if (log.isLoggable(Level.FINE)) {
                                log.fine("processing class: " + clazz.getName() + ", fieldType: " + nestedType.getName() + ", field: " + field.getName());
                            }
                            validate(nestedType, !containerElement);
                            // issue 21: the type is a valid structure; now verify the loader
                            // can actually instantiate it. The check runs after the structure
                            // validation so that unsupported types (a Float field, a
                            // Collection-typed field, an interface) keep their pre-issue-21
                            // UnsupportedTypeException contract.
                            checkNestedInstantiable(nestedType);
                        } catch (UnsupportedTypeException ute) {
                            if (ute.getTypeName() == null && ute.getFieldName() == null) {
                                throw new UnsupportedTypeException(clazz.getName(), field.getName(), ute.getClassName());
                            } else {
                                throw ute;
                            }
                        } catch (MissingOrderedFieldsException mofe) {
                            throw new UnsupportedTypeException(clazz.getName(), field.getName(), mofe.getClazz().getName());

                        }
                    }
                }
            }
            Class superClass = clazz.getSuperclass();
            if (superClass == null) {
                throw new UnsupportedTypeException(clazz.getName());
            }
            if (!(superClass.equals(Object.class))) {
                try {
                    // superclass fields are read as part of every instance, so the edge to
                    // the superclass is mandatory — it provides no base case (issue 02)
                    validate(superClass, true);
                } catch (UnsupportedTypeException ute) {
                    throw ute;
                } catch (MissingOrderedFieldsException mofe) {
                    if (!hasOrderedField) {
                        throw new MissingOrderedFieldsException(clazz, mofe);
                    }
                }
            } else {
                if (!hasOrderedField) {
                    throw new MissingOrderedFieldsException(clazz);
                }
            }

            if (ReflectionHelper.isDirectImplementsOrExtends(clazz, HasSubclass.class)) {
                HasSubclass<Class> hs;
                try {
                    hs = (HasSubclass<Class>) clazz.getDeclaredConstructor().newInstance();
                } catch (NoSuchMethodException | InstantiationException | InvocationTargetException e) {
                    // no no-arg constructor, an abstract class/interface, or the constructor threw
                    throw new ValidationInstantiationException(clazz, e);
                } catch (IllegalAccessException e) {
                    throw new ValidationIllegalAccessException(clazz, e);
                }
                for (Class c : hs.getSubclasses()) {
                    if (!supportedClasses.contains(c)) {
                        try {
                            Object obj = c.getDeclaredConstructor().newInstance();
                            if (!clazz.isInstance(obj)) {
                                throw new InheritanceException(c, clazz);
                            }
                        } catch (NoSuchMethodException | InstantiationException | InvocationTargetException e) {
                            // no no-arg constructor, an abstract class/interface, or the constructor threw
                            throw new ValidationInstantiationException(c, e);
                        } catch (IllegalAccessException e) {
                            throw new ValidationIllegalAccessException(c, e);
                        }
                        if (log.isLoggable(Level.FINE)) {
                            log.fine("processing class: " + c.getName() + " from StructureSwitch " + clazz.getName());
                        }
                        validate(c, false);
                    }
                }
            }

            // the class is a valid structure; now verify that the loader and the dumper
            // can actually access it. They invoke the getters and setters of every class
            // that declares ordered fields through reflection from the library package,
            // which the JVM rejects for a non-public class (IllegalAccessException). The
            // check runs last, after everything else about the class validated fine, so
            // it never masks a real structural problem - and it covers the validated root
            // class (which nobody instantiates) and every nested type under dump
            // validation, the two cases the issue-21 constructor check leaves open.
            if (!Modifier.isPublic(clazz.getModifiers())) {
                throw new InaccessibleStructureClassException(clazz);
            }

            // Success memoization (issue 24): the class is added to the supported set
            // only after the whole validation — fields, superclass chain, the
            // HasSubclass switch checks and the accessibility check above — completed
            // successfully. Adding it earlier let a retry (or a class nesting this one)
            // skip the failed switch checks and pass.
            supportedClasses.add(clazz);
        }
    }

}
