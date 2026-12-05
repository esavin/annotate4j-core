package annotate4j.core.tests.validation.data.staticstate;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * Structure containing a mandatory field of its own type — a recursion without a base
 * case. Used to verify that validation of a cyclic type graph terminates with a managed
 * exception: since issue 02 the validator rejects the structure with
 * {@code MandatoryRecursionException} (before issue 02 it passed validation, and loading
 * it recursed until {@code StackOverflowError}).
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
