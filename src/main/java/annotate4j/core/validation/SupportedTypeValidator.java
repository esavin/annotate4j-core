package annotate4j.core.validation;

import annotate4j.core.HasInheritor;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.*;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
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


    @Override
    public void validate(Class clazz) throws ValidationException {
        if (processedClasses.contains(clazz)) {
            return;
        }
        if (!inProgressClasses.add(clazz)) {
            // The class is already being validated up the call stack:
            // a cycle in the type graph, break the recursion.
            return;
        }
        try {
            doValidate(clazz);
            // Mark the class as processed only after a successful validation,
            // so that a failed validation is not "remembered" as a passed one.
            processedClasses.add(clazz);
        } finally {
            inProgressClasses.remove(clazz);
        }
    }

    private void doValidate(Class clazz) throws ValidationException {
        boolean hasOrderedField = false;
        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            FieldOrder order = AnnotationHelper.getAnnotationOrNull(clazz, field, FieldOrder.class);
            if (order != null) {
                if (!hasOrderedField) {
                    hasOrderedField = true;
                }
                Class fieldType = field.getType();
                if (supportedClasses.contains(fieldType)) {
                    continue;
                }
                if (List.class.isAssignableFrom(fieldType)) {
                    fieldType = ((Class) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]);
                    if (supportedClasses.contains(fieldType)) {
                        continue;
                    }
                }
                if (Map.class.isAssignableFrom(fieldType)) {
                    ParameterizedType mapType = (ParameterizedType) field.getGenericType();
                    validateContainerEntryType(clazz, field, (Class) mapType.getActualTypeArguments()[0]);
                    validateContainerEntryType(clazz, field, (Class) mapType.getActualTypeArguments()[1]);
                    continue;
                }
                if (fieldType.isArray()) {
                    fieldType = fieldType.getComponentType();
                    if (supportedClasses.contains(fieldType)) {
                        continue;
                    }
                }
                try {
                    if (log.isLoggable(Level.FINE)) {
                        log.fine("processing class: " + clazz.getName() + ", fieldType: " + fieldType.getName() + ", field: " + field.getName());
                    }
                    validate(fieldType);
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
                validate(superClass);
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

            if (ReflectionHelper.isDirectImplements(clazz, HasInheritor.class)) {
                HasInheritor<Class> hi;
                try {
                    hi = (HasInheritor<Class>) clazz.getDeclaredConstructor().newInstance();
                } catch (NoSuchMethodException | InstantiationException | InvocationTargetException e) {
                    // no no-arg constructor, an abstract class/interface, or the constructor threw
                    throw new ValidationInstantiationException(clazz, e);
                } catch (IllegalAccessException e) {
                    throw new ValidationIllegalAccessException(clazz, e);
                }
                for (Class c : hi.getInheritors()) {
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
