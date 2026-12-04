package annotate4j.core.tests.validation.data.staticstate;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * Valid structure containing a field of its own type.
 * Used to verify that validation of a cyclic type graph terminates.
 * <p/>
 * Intentionally not annotated with {@code CauseException}, so it is not picked up
 * by {@code ValidatorTest} scanning the {@code data} directory.
 *
 * @author Eugene Savin
 */
public class SelfReferencingStructure {

    @FieldOrder(index = 1)
    private int id;

    @FieldOrder(index = 2)
    private SelfReferencingStructure next;

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public SelfReferencingStructure getNext() {
        return next;
    }

    public void setNext(SelfReferencingStructure next) {
        this.next = next;
    }
}
