package annotate4j.core.tests.validation.data.nonpublic;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * A public structure extending {@link PkgPrivateBase}: must pass the accessibility check.
 *
 * @author Eugene Savin
 */
public class PublicChildOfPkgPrivateBase extends PkgPrivateBase {
    @FieldOrder(index = 1)
    private int value;

    public int getValue() {
        return value;
    }

    public void setValue(int value) {
        this.value = value;
    }
}
