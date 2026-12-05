package annotate4j.core.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import annotate4j.core.validation.exceptions.ValidationIllegalAccessException;
import annotate4j.core.validation.exceptions.ValidationInstantiationException;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Implements the Visitor design pattern. Visit all fields annotated with <code>FieldOrder</code> annotation and
 * call for each field <code>internalValidate</code> method.
 * <p/>
 * Add your custom validators in <code>internalValidate</code> method.
 *
 * @author Eugene Savin
 */
public class OrderedFieldValidator implements Validator {

    private static Logger log = Logger.getLogger(DuplicateFieldOrderIndexValidator.class.getName());

    private Set<Class> processedSwitches = new HashSet<Class>();
    private Set<Class> processedTypes = new HashSet<Class>();
    private final static Set<Class> systemTypes = new HashSet<Class>();

    static {
        systemTypes.add(String.class);
        systemTypes.add(Short.class);
        systemTypes.add(Integer.class);
        systemTypes.add(Byte.class);
        systemTypes.add(Long.class);
    }


    @Override
    public void validate(Class clazz) throws ValidationException {
        Class superClass = clazz.getSuperclass();
        if (superClass != null && !(superClass.equals(Object.class))) {
            validate(superClass);
        }
        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            FieldOrder order = AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class);
            if (order != null) {
                internalValidate(clazz, field);
            }
            Class fieldType = field.getType();
            if (Collection.class.isAssignableFrom(fieldType) && !List.class.equals(fieldType)) {
                // List is the only supported collection container type, and only with the
                // exact declared type java.util.List (issue 05): the loader and the dumper
                // dispatch on List.class, so a concrete implementation (ArrayList,
                // LinkedList, a user subtype, ...) or any other collection would be
                // silently read/written as zero bytes.
                throw new UnsupportedTypeException(clazz.getName(), field.getName(), fieldType.getName());
            }
            if (Map.class.isAssignableFrom(fieldType) && !Map.class.equals(fieldType)) {
                // same contract for maps (issue 05): only the exact declared type
                // java.util.Map is supported, not HashMap or any other Map subtype
                throw new UnsupportedTypeException(clazz.getName(), field.getName(), fieldType.getName());
            }
            if (List.class.equals(fieldType)) {
                fieldType = getListElementType(clazz, field);
            }
            if (!processedTypes.contains(fieldType)) {
                processedTypes.add(fieldType);
                if (!systemTypes.contains(fieldType)) {
                    if (log.isLoggable(Level.FINE)) {
                        log.fine("processing class: " + clazz.getName() + ", fieldType: " + fieldType.getName() + ", field: " + field.getName());
                    }
                    validate(fieldType);
                }
            }
        }

        if (ReflectionHelper.isDirectImplementsOrExtends(clazz, HasSubclass.class)) {
            if (!processedSwitches.contains(clazz)) {
                processedSwitches.add(clazz);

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
                    if (!processedTypes.contains(c)) {
                        processedTypes.add(c);
                        if (log.isLoggable(Level.FINE)) {
                            log.fine("processing class: " + c.getName() + " from " + clazz.getName());
                        }
                        validate(c);
                    }
                }
            }
        }
    }

    private Class getListElementType(Class clazz, Field field) throws UnsupportedTypeException {
        Type genericType = field.getGenericType();
        if (!(genericType instanceof ParameterizedType)) {
            // raw List without a generic parameter
            throw new UnsupportedTypeException(clazz.getName(), field.getName(), field.getType().getName());
        }
        Type elementType = ((ParameterizedType) genericType).getActualTypeArguments()[0];
        if (!(elementType instanceof Class)) {
            // nested generics such as List<List<String>> are not supported
            throw new UnsupportedTypeException(clazz.getName(), field.getName(), elementType.toString());
        }
        return (Class) elementType;
    }

    private void internalValidate(Class clazz, Field field) throws ValidationException {
        new SetterValidator(field).validate(clazz);
        new GetterValidator(field).validate(clazz);
        new ContainerValidator(field).validate(clazz);
    }
}
