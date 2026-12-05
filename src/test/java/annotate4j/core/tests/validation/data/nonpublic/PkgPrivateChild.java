package annotate4j.core.tests.validation.data.nonpublic;

import annotate4j.core.bin.annotation.FieldOrder;

/**
 * A package-private subclass of the public {@link PublicParent}, declaring an ordered
 * field of its own: invalidating it as the root must fail, although its parent is public.
 *
 * @author Eugene Savin
 */
class PkgPrivateChild extends PublicParent {
    @FieldOrder(index = 2)
    private int extra;

    public int getExtra() {
        return extra;
    }

    public void setExtra(int extra) {
        this.extra = extra;
    }
}
