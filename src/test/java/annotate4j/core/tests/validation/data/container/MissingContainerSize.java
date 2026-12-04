package annotate4j.core.tests.validation.data.container;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.tests.utils.CauseException;
import annotate4j.core.validation.exceptions.MissingContainerSizeException;

import java.util.List;

/**
 * A container field without {@code @ContainerSize} is a configuration error (issue 14):
 * the number of elements is unknown, so the structure must be rejected by the validator.
 *
 * @author Eugene Savin
 */
@CauseException(exception = MissingContainerSizeException.class)
public class MissingContainerSize {

    @FieldOrder(index = 1)
    private List<MissingContainerSize> list;

    public List<MissingContainerSize> getList() {
        return list;
    }

    public void setList(List<MissingContainerSize> list) {
        this.list = list;
    }
}
