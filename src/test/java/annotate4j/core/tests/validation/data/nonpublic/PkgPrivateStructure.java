package annotate4j.core.tests.validation.data.nonpublic;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * A package-private structure class with public accessors: the JVM still rejects their
 * reflective invocation from another package, because the declaring class is not public.
 *
 * @author Eugene Savin
 */
class PkgPrivateStructure {
    @FieldOrder(index = 1)
    private int value;

    public int getValue() {
        return value;
    }

    public void setValue(int value) {
        this.value = value;
    }
}
