package annotate4j.core.tests.validation.data.nonpublic;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * A public structure whose nested structure type {@link PkgPrivateStructure} is not public.
 *
 * @author Eugene Savin
 */
public class PublicWithNested {
    @FieldOrder(index = 1)
    private PkgPrivateStructure nested;

    public PkgPrivateStructure getNested() {
        return nested;
    }

    public void setNested(PkgPrivateStructure nested) {
        this.nested = nested;
    }
}
