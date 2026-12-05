package annotate4j.core.tests.validation.data.nonpublic;

/**
 * A public structure whose package-private superclass
 * {@link PkgPrivateOrderedParent} declares an ordered field.
 *
 * @author Eugene Savin
 */
public class PublicChildOfPkgPrivateOrderedParent extends PkgPrivateOrderedParent {
}
