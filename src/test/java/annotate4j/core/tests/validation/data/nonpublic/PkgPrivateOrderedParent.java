package annotate4j.core.tests.validation.data.nonpublic;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * A package-private superclass WITH an ordered field: the loader and the dumper must invoke
 * its accessors, which the JVM rejects because the class is not public.
 *
 * @author Eugene Savin
 */
class PkgPrivateOrderedParent {
    @FieldOrder(index = 1)
    private int inherited;

    public int getInherited() {
        return inherited;
    }

    public void setInherited(int inherited) {
        this.inherited = inherited;
    }
}
