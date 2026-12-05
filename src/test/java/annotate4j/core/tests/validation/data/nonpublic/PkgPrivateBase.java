package annotate4j.core.tests.validation.data.nonpublic;

/**
 * A package-private superclass WITHOUT ordered fields: the loader and the dumper never
 * access any of its members, so a public subclass of it is a perfectly valid structure.
 *
 * @author Eugene Savin
 */
class PkgPrivateBase {
    private String label;

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }
}
