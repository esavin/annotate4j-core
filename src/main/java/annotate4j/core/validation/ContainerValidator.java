package annotate4j.core.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ContainerSizeHelper;
import annotate4j.core.bin.utils.FieldsBuilder;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.*;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author Eugene Savin
 */
public class ContainerValidator extends FieldValidator {

    public ContainerValidator(Field field) {
        super(field);
    }

    @Override
    public void validate(Class clazz) throws ValidationException {
        ContainerSize cs = AnnotationHelper.getAnnotationOrNull(field, ContainerSize.class);
        if (cs == null) {
            // a container field (List/Map/array) without @ContainerSize is a configuration
            // error (issue 14): the number of elements is unknown, so the structure is not
            // loadable — declare a fixed size, a counter field, or untilEof = true
            if (isContainer(field.getType())) {
                throw new MissingContainerSizeException(clazz, field);
            }
            return;
        }
        if (field.getType().equals(String.class)
                && AnnotationHelper.getAnnotationOrNull(field, StringTerminator.class) != null) {
            // the two annotations disagree on how the value is delimited: the loader reads
            // up to the terminator and ignores the size, the dumper enforces the size - a
            // String field can not carry both
            throw new AmbiguousStringSizeException(clazz, field);
        }
        // the declaration rules are shared with the loader and the dumper (issue 16):
        // value() == -1 means "no fixed size", value() >= 0 - including zero - is a valid
        // fixed size, value() < -1 is a configuration error, the fixed size / counter
        // field / until-EOF sources are mutually exclusive, and the corrector is only
        // allowed in the counter-based mode
        switch (ContainerSizeHelper.checkDeclaration(cs)) {
            case UNTIL_EOF_COMBINATION:
                throw new AmbiguousUntilEofException(clazz, field, cs);
            case FIXED_AND_COUNTER:
                throw new AmbiguousContainerSizeValueException(clazz, field, cs);
            case NEGATIVE_FIXED_SIZE:
                throw new InvalidContainerSizeException(clazz, field, cs);
            case MISPLACED_CORRECTOR:
                throw new InvalidContainerSizeCorrectorException(clazz, field, cs);
            case NO_SIZE_SOURCE:
                throw new MissingContainerSizeSourceException(clazz, field);
            default:
                break;
        }
        if (cs.untilEof()) {
            if (!isContainer(field.getType())) {
                // until-EOF reading applies to List/Map/array containers only
                throw new UnsupportedTypeException(clazz.getName(), field.getName(), field.getType().getName());
            }
            return;
        }
        if (cs.value() != -1) {
            // a fixed size, including zero: nothing else to resolve
            return;
        }
        String fieldName = cs.fieldName();
        boolean hasField = false;

        Set<Field> fields = FieldsBuilder.buildFields(clazz);
        Field ff = null;
        for (Field f : fields) {
            if (f.getName().equals(fieldName)) {
                hasField = true;
                ff = f;
                break;
            }
        }
        if (hasField) {
            Class type = ff.getType();
            checkForNumberType(clazz, type, fieldName);
            FieldOrder csAnnotation = ff.getAnnotation(FieldOrder.class);
            FieldOrder containerAnnotation = field.getAnnotation(FieldOrder.class);
            if (csAnnotation.index() > containerAnnotation.index()) {
                throw new CounterFieldNotInitializedException(clazz, field, ff);
            }
        } else {
            Method m;
            try {
                m = ReflectionHelper.getGetter(clazz, cs.fieldName());
            } catch (NoSuchMethodException e) {
                throw new MissingContainerSizeFieldException(clazz, field, cs.fieldName());
            }
            checkForNumberType(clazz, m.getReturnType(), cs.fieldName());
        }


    }

    private void checkForNumberType(Class clazz, Class type, String fieldName) throws WrongContainerSizeTypeException {
        if (!(Number.class.isAssignableFrom(type) || type.equals(int.class) ||
                type.equals(long.class) || type.equals(byte.class)
                || type.equals(short.class))) {
            throw new WrongContainerSizeTypeException(clazz, field, fieldName, type.getName());
        }
    }

    /**
     * A container field is an array or a field declared with exactly the {@code List} or
     * {@code Map} type (issue 05): concrete container subtypes are not supported containers —
     * the loader and the dumper dispatch on the exact {@code List}/{@code Map} classes — and
     * are rejected with {@code UnsupportedTypeException} by the type validators.
     */
    private static boolean isContainer(Class type) {
        return type.isArray() || List.class.equals(type) || Map.class.equals(type);
    }
}
