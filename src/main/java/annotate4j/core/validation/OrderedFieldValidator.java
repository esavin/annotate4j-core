package annotate4j.core.validation;

import annotate4j.core.HasInheritor;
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
            FieldOrder order = AnnotationHelper.getAnnotationOrNull(clazz, field, FieldOrder.class);
            if (order != null) {
                internalValidate(clazz, field);
            }
            Class fieldType = field.getType();
            if (Collection.class.isAssignableFrom(fieldType) && !List.class.isAssignableFrom(fieldType)) {
                // List is the only supported collection container type.
                throw new UnsupportedTypeException(clazz.getName(), field.getName(), fieldType.getName());
            }
            if (List.class.isAssignableFrom(fieldType)) {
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

        if (ReflectionHelper.isDirectImplements(clazz, HasInheritor.class)) {
            if (!processedSwitches.contains(clazz)) {
                processedSwitches.add(clazz);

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
