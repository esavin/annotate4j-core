package annotate4j.core.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.GenericTypeResolver;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.*;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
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

    // Validation state is kept per validator instance (ValidatorImpl creates a new
    // SupportedTypeValidator per validate() call), not in JVM-wide static fields.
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


    @Override
    public void validate(Class clazz) throws ValidationException {
        validate(clazz, false);
    }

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
                // A container element (List/Map/array) is read only when the container is
                // non-empty, so a container edge may terminate a recursion with an empty
                // container; a direct nested-structure field is read unconditionally
                // (issue 02).
                boolean containerElement = false;
                if (isUnsupportedContainerSubtype(fieldType)) {
                    // issue 05: the loader and the dumper dispatch containers on the exact
                    // List/Map classes (GenericLoader.readContainer,
                    // OutputStreamBuilder.writeContainer), so a concrete container subtype
                    // would be treated as a nested structure and its content silently
                    // read/written as zero bytes — reject it up front
                    throw new UnsupportedTypeException(clazz.getName(), field.getName(), fieldType.getName());
                }
                if (List.class.equals(fieldType)) {
                    // issue 18: the element type is resolved through the shared generic
                    // resolution rules — a raw, nested, wildcard or type-variable List
                    // yields null here and is rejected with UnsupportedTypeException
                    // instead of an unchecked ClassCastException
                    Class<?> elementType = GenericTypeResolver.resolveClassArgument(field, 0);
                    if (elementType == null) {
                        throw new UnsupportedTypeException(clazz.getName(), field.getName(),
                                field.getGenericType().getTypeName());
                    }
                    fieldType = elementType;
                    if (supportedClasses.contains(fieldType)) {
                        continue;
                    }
                    containerElement = true;
                }
                if (Map.class.equals(fieldType)) {
                    // issue 18: same shared resolution rules for the key and the value
                    Class<?> keyType = GenericTypeResolver.resolveClassArgument(field, 0);
                    Class<?> valueType = GenericTypeResolver.resolveClassArgument(field, 1);
                    if (keyType == null || valueType == null) {
                        throw new UnsupportedTypeException(clazz.getName(), field.getName(),
                                field.getGenericType().getTypeName());
                    }
                    validateContainerEntryType(clazz, field, keyType);
                    validateContainerEntryType(clazz, field, valueType);
                    continue;
                }
                if (fieldType.isArray()) {
                    fieldType = fieldType.getComponentType();
                    if (supportedClasses.contains(fieldType)) {
                        continue;
                    }
                    containerElement = true;
                }
                try {
                    if (log.isLoggable(Level.FINE)) {
                        log.fine("processing class: " + clazz.getName() + ", fieldType: " + fieldType.getName() + ", field: " + field.getName());
                    }
                    validate(fieldType, !containerElement);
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

        if (!supportedClasses.contains(clazz)) {
            supportedClasses.add(clazz);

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
                        validate(c);
                    }
                }
            }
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

    private void validateContainerEntryType(Class clazz, Field field, Class entryType) throws ValidationException {
        if (supportedClasses.contains(entryType)) {
            return;
        }
        try {
            if (log.isLoggable(Level.FINE)) {
                log.fine("processing class: " + clazz.getName() + ", entryType: " + entryType.getName() + ", field: " + field.getName());
            }
            validate(entryType);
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
