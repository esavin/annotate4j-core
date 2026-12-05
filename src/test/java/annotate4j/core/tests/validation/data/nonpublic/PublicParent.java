package annotate4j.core.tests.validation.data.nonpublic;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * A public structure; its subclass {@link PkgPrivateChild} is package-private.
 *
 * @author Eugene Savin
 */
public class PublicParent {
    @FieldOrder(index = 1)
    private int value;

    public int getValue() {
        return value;
    }

    public void setValue(int value) {
        this.value = value;
    }
}
