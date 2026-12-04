package annotate4j.core.tests.validation.data.staticstate;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * Structure with an unsupported field type ({@code float}).
 * A dedicated class for the test that checks that different validator instances
 * do not share validation state.
 * <p/>
 * Intentionally not annotated with {@code CauseException}, so it is not picked up
 * by {@code ValidatorTest} scanning the {@code data} directory.
 *
 * @author Eugene Savin
 */
public class AnotherInvalidFloatStructure {

    @FieldOrder(index = 1)
    private float floatField;

    public float getFloatField() {
        return floatField;
    }

    public void setFloatField(float floatField) {
        this.floatField = floatField;
    }
}
