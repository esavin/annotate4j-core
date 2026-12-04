package annotate4j.core.tests.validation.data.staticstate;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * Structure with an unsupported field type ({@code float}).
 * Used to verify that a failed validation is not "remembered" as a successful one.
 * <p/>
 * Intentionally not annotated with {@code CauseException}, so it is not picked up
 * by {@code ValidatorTest} scanning the {@code data} directory.
 *
 * @author Eugene Savin
 */
public class InvalidFloatStructure {

    @FieldOrder(index = 1)
    private float floatField;

    public float getFloatField() {
        return floatField;
    }

    public void setFloatField(float floatField) {
        this.floatField = floatField;
    }
}
