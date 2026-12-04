package annotate4j.core.tests.validation.data.container;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.tests.utils.CauseException;
import annotate4j.core.validation.exceptions.AmbiguousUntilEofException;

import java.util.List;

/**
 * {@code @ContainerSize(untilEof = true)} combined with a fixed {@code value()} is a
 * contradictory declaration (issue 14): an until-EOF container has no fixed size, so the
 * structure must be rejected by the validator.
 *
 * @author Eugene Savin
 */
@CauseException(exception = AmbiguousUntilEofException.class)
public class AmbiguousUntilEof {

    @FieldOrder(index = 1)
    @ContainerSize(untilEof = true, value = 2)
    private List<AmbiguousUntilEof> list;

    public List<AmbiguousUntilEof> getList() {
        return list;
    }

    public void setList(List<AmbiguousUntilEof> list) {
        this.list = list;
    }
}
