package annotate4j.core.tests.validation.data.hasinheritor;

import annotate4j.core.HasInheritor;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.tests.utils.CauseException;
import annotate4j.core.validation.exceptions.ValidationInstantiationException;

import java.util.Collection;
import java.util.Collections;

/**
 * Issue 15: a HasInheritor class whose no-arg constructor throws. The validators
 * instantiate such classes reflectively to read the inheritors; the constructor
 * failure must surface as the typed {@code ValidationInstantiationException},
 * not as the raw constructor exception sneaky-thrown by the deprecated
 * {@code Class.newInstance()}.
 *
 * @author Eugene Savin
 */
@CauseException(exception = ValidationInstantiationException.class)
public class ThrowingConstructor implements HasInheritor<ThrowingConstructor> {

    @FieldOrder(index = 1)
    private int field1;

    public ThrowingConstructor() {
        throw new IllegalStateException("constructor failure");
    }

    public int getField1() {
        return field1;
    }

    public void setField1(int field1) {
        this.field1 = field1;
    }

    @Override
    public Class<? extends ThrowingConstructor> getInheritor() {
        return ThrowingConstructor.class;
    }

    @Override
    public Collection<Class<? extends ThrowingConstructor>> getInheritors() {
        return Collections.singletonList(ThrowingConstructor.class);
    }
}
