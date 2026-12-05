package annotate4j.core.validation.exceptions;

import annotate4j.core.bin.annotation.ContainerSize;

import java.lang.reflect.Field;

/**
 * Raised when {@code @ContainerSize(untilEof = true)} is combined with {@code value()},
 * {@code fieldName()} or {@code corrector()}: an until-EOF container has no fixed or
 * counter-based size, so the declaration is contradictory (issues 14, 16).
 *
 * @author Eugene Savin
 */
public class AmbiguousUntilEofException extends ValidationException {

    private Class clazz;
    private Field field;
    private ContainerSize containerSize;

    public AmbiguousUntilEofException(Class clazz, Field field, ContainerSize containerSize) {
        this.clazz = clazz;
        this.field = field;
        this.containerSize = containerSize;
    }

    public Class getClazz() {
        return clazz;
    }

    public Field getField() {
        return field;
    }

    @Override
    public String getMessage() {
        return "Container field " + field.getName() + " in class " + clazz.getName()
                + " declares @ContainerSize(untilEof = true) together with value()="
                + containerSize.value() + ", fieldName()='" + containerSize.fieldName()
                + "' and corrector()=" + containerSize.corrector()
                + ": until-EOF reading can not be combined with a fixed or counter-based size";
    }
}
